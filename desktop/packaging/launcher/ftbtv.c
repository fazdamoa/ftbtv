/*
 * ftbtv-app.exe: native Windows launcher for the ftbtv desktop app.
 *
 * Starts the bundled JVM in-process through runtime\bin\server\jvm.dll (JNI_CreateJavaVM), like IntelliJ's launcher,
 * so the process the user sees is ftbtv-app.exe with our icon, and taskbar grouping/pinning works.
 *
 * Install layout (see desktop/packaging/README.md):
 *   <dir>\ftbtv-app.exe      this file
 *   <dir>\app\ftbtv.cfg      generated at package time (main class, classpath, JVM options)
 *   <dir>\app\*.jar
 *   <dir>\runtime\           Java runtime (Temurin JRE)
 *   <dir>\mpv\               libmpv-2.dll, openssl.cnf
 *
 * ftbtv.cfg (UTF-8, one key=value per line, '#' comments, repeatable keys allowed for classpath/jvm/arg):
 *   main=app.ftbtv.desktop.MainKt
 *   classpath=app\foo.jar          (relative to <dir>; one line per entry)
 *   jvm=-Xmx1g                      (one JVM option per line; ${APPDIR} expands to <dir>)
 *   arg=--something                 (default program argument, placed before the command line's own)
 *   version=1.0.0 (1)               (informational, logged)
 *
 * The launcher always adds: -Dftbtv.home=<dir> -Dftbtv.mpvDir=<dir>\mpv -Dftbtv.launcher=<dir>\ftbtv-app.exe
 *   -Dsun.awt.noerasebackground=true (mpv's video Canvas)
 *   -Djava.class.path=... -XX:ErrorFile=%LOCALAPPDATA%\ftbtv-app\logs\hs_err_pid%p.log
 *
 * Logging: %LOCALAPPDATA%\ftbtv-app\logs\launcher.log (previous run kept as launcher.prev.log). In the default (GUI) mode
 * the JVM's stdout/stderr go there too. With --console (or env FTBTV_CONSOLE=1) the launcher attaches to the parent
 * console (or opens a new one), or keeps std handles it was started with (`ftbtv-app.exe --console > out.txt 2>&1`),
 * and sends stdout/stderr there instead. --console is not passed on to the app.
 *
 * While running it holds the named mutex "app.ftbtv.desktop.running"; the installer uses it to detect a running app.
 *
 * APP_NAME is what people see. APP_DIR (data folder), AUMID and RUNNING_MUTEX identify the app to Windows; they must match
 * installer/ftbtv.nsi and DesktopPaths.APP_DIR_NAME.
 */
#define WIN32_LEAN_AND_MEAN
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <shellapi.h>
#include <shlobj.h>
#include <fcntl.h>
#include <io.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>

#include <jni.h> /* from the build JDK; Windows jni_md.h is in launcher/include */

#define APP_NAME L"ftbtv"
#define APP_DIR L"ftbtv-app"
#define AUMID L"app.ftbtv.desktop"
#define RUNNING_MUTEX L"app.ftbtv.desktop.running"
#define MAX_OPTS 512
#define JVM_THREAD_STACK (8u * 1024u * 1024u)

typedef jint(JNICALL *CreateJavaVM_t)(JavaVM **, void **, void *);
typedef HRESULT(WINAPI *SetAumid_t)(PCWSTR);

static HANDLE g_log = INVALID_HANDLE_VALUE;
static HANDLE g_console = INVALID_HANDLE_VALUE;
static CRITICAL_SECTION g_log_lock;

/* ---------- small helpers ---------------------------------------------------------------------------------------- */

static void *xmalloc(size_t n) {
    void *p = calloc(1, n ? n : 1);
    if (!p) {
        MessageBoxW(NULL, L"Out of memory.", APP_NAME, MB_ICONERROR);
        ExitProcess(1);
    }
    return p;
}

static wchar_t *wdup(const wchar_t *s) {
    size_t n = wcslen(s) + 1;
    wchar_t *d = xmalloc(n * sizeof(wchar_t));
    memcpy(d, s, n * sizeof(wchar_t));
    return d;
}

static wchar_t *wcat3(const wchar_t *a, const wchar_t *b, const wchar_t *c) {
    size_t n = wcslen(a) + wcslen(b) + wcslen(c) + 1;
    wchar_t *d = xmalloc(n * sizeof(wchar_t));
    _snwprintf(d, n, L"%ls%ls%ls", a, b, c);
    return d;
}

static char *utf8_from_w(const wchar_t *w) {
    int n = WideCharToMultiByte(CP_UTF8, 0, w, -1, NULL, 0, NULL, NULL);
    char *s = xmalloc(n > 0 ? (size_t)n : 1);
    if (n > 0) WideCharToMultiByte(CP_UTF8, 0, w, -1, s, n, NULL, NULL);
    return s;
}

static wchar_t *w_from_utf8(const char *s, int len) {
    int n = MultiByteToWideChar(CP_UTF8, 0, s, len, NULL, 0);
    wchar_t *w = xmalloc(((size_t)n + 1) * sizeof(wchar_t));
    if (n > 0) MultiByteToWideChar(CP_UTF8, 0, s, len, w, n);
    w[n] = 0;
    return w;
}

/* JavaVMOption strings are in the platform (ANSI) code page. Returns NULL if the text can't be represented. */
static char *acp_from_w(const wchar_t *w) {
    BOOL lossy = FALSE;
    int n = WideCharToMultiByte(CP_ACP, WC_NO_BEST_FIT_CHARS, w, -1, NULL, 0, NULL, &lossy);
    if (n <= 0 || lossy) return NULL;
    char *s = xmalloc((size_t)n);
    WideCharToMultiByte(CP_ACP, WC_NO_BEST_FIT_CHARS, w, -1, s, n, NULL, &lossy);
    if (lossy) { free(s); return NULL; }
    return s;
}

/* A path the JVM can take in an option string: as is if the ANSI code page can hold it, else its 8.3 short form. */
static wchar_t *jvm_safe_path(const wchar_t *path) {
    char *a = acp_from_w(path);
    if (a) { free(a); return wdup(path); }
    DWORD n = GetShortPathNameW(path, NULL, 0);
    if (n) {
        wchar_t *s = xmalloc((n + 1) * sizeof(wchar_t));
        if (GetShortPathNameW(path, s, n + 1)) {
            a = acp_from_w(s);
            if (a) { free(a); return s; }
        }
        free(s);
    }
    return NULL;
}

/* ---------- logging ---------------------------------------------------------------------------------------------- */

static void write_handle(HANDLE h, const char *s, DWORD n) {
    if (h == INVALID_HANDLE_VALUE || h == NULL) return;
    DWORD w;
    WriteFile(h, s, n, &w, NULL);
}

static void logf(const char *fmt, ...) {
    char buf[4096];
    SYSTEMTIME t;
    GetLocalTime(&t);
    int p = _snprintf(buf, sizeof buf, "%04d-%02d-%02d %02d:%02d:%02d.%03d [launcher] ", t.wYear, t.wMonth, t.wDay,
                      t.wHour, t.wMinute, t.wSecond, t.wMilliseconds);
    va_list ap;
    va_start(ap, fmt);
    int q = _vsnprintf(buf + p, sizeof buf - p - 3, fmt, ap);
    va_end(ap);
    if (q < 0) q = (int)(sizeof buf - p - 3);
    p += q;
    buf[p++] = '\r';
    buf[p++] = '\n';
    EnterCriticalSection(&g_log_lock);
    write_handle(g_log, buf, (DWORD)p);
    write_handle(g_console, buf, (DWORD)p);
    LeaveCriticalSection(&g_log_lock);
}

/* HotSpot's own messages (e.g. "Error occurred during initialization of VM") come through here. */
static jint JNICALL jvm_vfprintf(FILE *fp, const char *fmt, va_list ap) {
    (void)fp;
    char buf[8192];
    int n = _vsnprintf(buf, sizeof buf - 1, fmt, ap);
    if (n < 0) n = (int)strlen(buf);
    if (n > (int)sizeof buf - 1) n = (int)sizeof buf - 1;
    EnterCriticalSection(&g_log_lock);
    write_handle(g_log, buf, (DWORD)n);
    write_handle(g_console, buf, (DWORD)n);
    LeaveCriticalSection(&g_log_lock);
    return n;
}

static wchar_t *g_log_path;

static void fail(const wchar_t *fmt, ...) {
    wchar_t msg[4096];
    va_list ap;
    va_start(ap, fmt);
    _vsnwprintf(msg, 4000, fmt, ap);
    va_end(ap);
    msg[4000] = 0;
    char *u = utf8_from_w(msg);
    logf("FATAL: %s", u);
    free(u);
    wchar_t full[4600];
    _snwprintf(full, 4600, L"ftbtv couldn't start.\n\n%ls\n\nDetails are in:\n%ls", msg,
               g_log_path ? g_log_path : L"(no log file)");
    full[4599] = 0;
    MessageBoxW(NULL, full, APP_NAME, MB_ICONERROR | MB_OK | MB_SETFOREGROUND);
    ExitProcess(1);
}

static wchar_t *local_appdata(void) {
    wchar_t buf[MAX_PATH * 2];
    DWORD n = GetEnvironmentVariableW(L"LOCALAPPDATA", buf, MAX_PATH * 2);
    if (n == 0 || n >= MAX_PATH * 2) {
        if (FAILED(SHGetFolderPathW(NULL, CSIDL_LOCAL_APPDATA | CSIDL_FLAG_CREATE, NULL, 0, buf))) return NULL;
    }
    return wdup(buf);
}

static void open_log(void) {
    wchar_t *lad = local_appdata();
    if (!lad) return;
    wchar_t *d1 = wcat3(lad, L"\\", APP_DIR);
    wchar_t *d2 = wcat3(d1, L"\\logs", L"");
    CreateDirectoryW(d1, NULL);
    CreateDirectoryW(d2, NULL);
    g_log_path = wcat3(d2, L"\\launcher.log", L"");
    wchar_t *prev = wcat3(d2, L"\\launcher.prev.log", L"");
    MoveFileExW(g_log_path, prev, MOVEFILE_REPLACE_EXISTING);
    SECURITY_ATTRIBUTES sa = {sizeof sa, NULL, TRUE}; /* inheritable: child processes may write to it too */
    g_log = CreateFileW(g_log_path, GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, &sa,
                        CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (g_log == INVALID_HANDLE_VALUE) {
        /* Another instance still has it open without delete sharing: append instead. */
        g_log = CreateFileW(g_log_path, FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, &sa,
                            OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    }
    free(prev); free(d2); free(d1); free(lad);
}

/* The C runtime (ucrtbase, shared with jvm.dll) set up fds 1/2 at process start, when a GUI process has no std
   handles. HotSpot writes some messages (e.g. the text of "VM warning:" lines) straight to them, so point them at h. */
static void redirect_crt(HANDLE h) {
    for (int fd = 1; fd <= 2; fd++) {
        HANDLE dup;
        if (!DuplicateHandle(GetCurrentProcess(), h, GetCurrentProcess(), &dup, 0, TRUE, DUPLICATE_SAME_ACCESS)) continue;
        int cfd = _open_osfhandle((intptr_t)dup, _O_WRONLY | _O_BINARY);
        if (cfd < 0) { CloseHandle(dup); continue; }
        if (cfd != fd) {
            _dup2(cfd, fd);
            _close(cfd);
        }
    }
    setvbuf(stdout, NULL, _IONBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);
}

static BOOL usable_handle(HANDLE h) {
    return h != NULL && h != INVALID_HANDLE_VALUE && GetFileType(h) != FILE_TYPE_UNKNOWN;
}

/* --console: keep std handles we were started with (e.g. `ftbtv-app.exe --console > out.txt 2>&1`), else attach to the
   parent's console or open a new one. */
static void open_console(void) {
    HANDLE inherited = GetStdHandle(STD_OUTPUT_HANDLE);
    if (usable_handle(inherited)) {
        DuplicateHandle(GetCurrentProcess(), inherited, GetCurrentProcess(), &g_console, 0, TRUE, DUPLICATE_SAME_ACCESS);
        return;
    }
    if (!AttachConsole(ATTACH_PARENT_PROCESS)) AllocConsole();
    SECURITY_ATTRIBUTES sa = {sizeof sa, NULL, TRUE};
    g_console = CreateFileW(L"CONOUT$", GENERIC_READ | GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, &sa,
                            OPEN_EXISTING, 0, NULL);
    SetConsoleOutputCP(CP_UTF8);
}

/* ---------- process hardening ------------------------------------------------------------------------------------ */

/* DLLs named without a path are only looked for in the install folder, System32 and folders added on purpose: never in the
   current directory or on the PATH. Must run before anything is loaded. (Windows 8 or newer; 7 with KB2533623.) */
static void restrict_dll_search(void) {
    typedef BOOL(WINAPI *SetDefaultDllDirectories_t)(DWORD);
    SetDefaultDllDirectories_t set =
        (SetDefaultDllDirectories_t)(void *)GetProcAddress(GetModuleHandleW(L"kernel32.dll"), "SetDefaultDllDirectories");
    if (set) set(0x00001000 /* LOAD_LIBRARY_SEARCH_DEFAULT_DIRS */);
    SetDllDirectoryW(L"");
}

/* Adds dir to the folders searched for DLLs, for good (SetDllDirectoryW holds only one, and the app sets its own later). */
static void add_dll_dir(const wchar_t *dir) {
    typedef void *(WINAPI *AddDllDirectory_t)(PCWSTR);
    AddDllDirectory_t add = (AddDllDirectory_t)(void *)GetProcAddress(GetModuleHandleW(L"kernel32.dll"), "AddDllDirectory");
    if (add) add(dir);
}

static void set_env(const wchar_t *name, const wchar_t *value, BOOL keep_existing) {
    if (keep_existing && GetEnvironmentVariableW(name, NULL, 0) != 0) return;
    _wputenv_s(name, value); /* the C runtime's copy, which libmpv reads (it uses the same ucrtbase), and the process's */
}

/* The libraries inside libmpv have the paths of the machine it was built on compiled in ("/__w/…"), which Windows reads as
   \__w\… on the current drive: a folder any user of this PC may create. OpenSSL would load its configuration from there,
   which can name DLLs to load. Point all of them at the install folder instead. */
static void set_library_paths(const wchar_t *appdir) {
    wchar_t *mpv = wcat3(appdir, L"\\mpv", L"");
    wchar_t *conf = wcat3(mpv, L"\\openssl.cnf", L"");
    set_env(L"OPENSSL_CONF", conf, FALSE);
    set_env(L"OPENSSL_MODULES", mpv, FALSE);
    set_env(L"SSL_CERT_DIR", mpv, TRUE);
    wchar_t *cert = wcat3(mpv, L"\\cert.pem", L""); /* doesn't exist; certificates come from Windows' own store */
    set_env(L"SSL_CERT_FILE", cert, TRUE);
    set_env(L"FONTCONFIG_PATH", mpv, TRUE);
    set_env(L"XML_CATALOG_FILES", L" ", TRUE);
    free(cert); free(conf); free(mpv);
}

/* ---------- config ----------------------------------------------------------------------------------------------- */

typedef struct {
    wchar_t *main;
    wchar_t *version;
    wchar_t *classpath[MAX_OPTS];
    int n_classpath;
    wchar_t *jvm[MAX_OPTS];
    int n_jvm;
    wchar_t *args[MAX_OPTS];
    int n_args;
} Config;

static wchar_t *trim(wchar_t *s) {
    while (*s == L' ' || *s == L'\t') s++;
    size_t n = wcslen(s);
    while (n && (s[n - 1] == L' ' || s[n - 1] == L'\t' || s[n - 1] == L'\r')) s[--n] = 0;
    return s;
}

/* Replaces every ${APPDIR} in s. */
static wchar_t *expand(const wchar_t *s, const wchar_t *appdir) {
    const wchar_t *tok = L"${APPDIR}";
    size_t tl = wcslen(tok), al = wcslen(appdir), count = 0;
    for (const wchar_t *p = wcsstr(s, tok); p; p = wcsstr(p + tl, tok)) count++;
    wchar_t *out = xmalloc((wcslen(s) + count * al + 1) * sizeof(wchar_t));
    wchar_t *o = out;
    for (const wchar_t *p = s;;) {
        const wchar_t *hit = wcsstr(p, tok);
        if (!hit) { wcscpy(o, p); break; }
        memcpy(o, p, (size_t)(hit - p) * sizeof(wchar_t)); o += hit - p;
        memcpy(o, appdir, al * sizeof(wchar_t)); o += al;
        p = hit + tl;
    }
    return out;
}

static void read_config(const wchar_t *path, const wchar_t *appdir, Config *c) {
    HANDLE h = CreateFileW(path, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, 0, NULL);
    if (h == INVALID_HANDLE_VALUE) fail(L"The file %ls is missing (error %lu). Reinstalling ftbtv should fix this.", path, GetLastError());
    DWORD size = GetFileSize(h, NULL), got = 0;
    char *buf = xmalloc(size + 1);
    if (!ReadFile(h, buf, size, &got, NULL) || got != size) fail(L"Couldn't read %ls (error %lu).", path, GetLastError());
    CloseHandle(h);
    const char *p = buf;
    if (size >= 3 && (unsigned char)p[0] == 0xEF && (unsigned char)p[1] == 0xBB && (unsigned char)p[2] == 0xBF) p += 3;
    wchar_t *text = w_from_utf8(p, (int)(buf + size - p));
    free(buf);
    for (wchar_t *line = text, *next; line; line = next) {
        next = wcschr(line, L'\n');
        if (next) *next++ = 0;
        line = trim(line);
        if (!*line || *line == L'#') continue;
        wchar_t *eq = wcschr(line, L'=');
        if (!eq) continue;
        *eq = 0;
        wchar_t *key = trim(line), *val = trim(eq + 1);
        if (!wcscmp(key, L"main")) c->main = wdup(val);
        else if (!wcscmp(key, L"version")) c->version = wdup(val);
        else if (!wcscmp(key, L"classpath") && c->n_classpath < MAX_OPTS) c->classpath[c->n_classpath++] = wdup(val);
        else if (!wcscmp(key, L"jvm") && c->n_jvm < MAX_OPTS) c->jvm[c->n_jvm++] = expand(val, appdir);
        else if (!wcscmp(key, L"arg") && c->n_args < MAX_OPTS) c->args[c->n_args++] = expand(val, appdir);
    }
    free(text);
    if (!c->main || !*c->main) fail(L"%ls has no main= line.", path);
    if (c->n_classpath == 0) fail(L"%ls has no classpath= lines.", path);
}

/* ---------- JVM -------------------------------------------------------------------------------------------------- */

typedef struct {
    Config cfg;
    wchar_t *appdir, *exe;
    wchar_t **user_args;
    int n_user_args;
    int exit_code;
} Launch;

static JavaVMOption g_opts[MAX_OPTS + 16];
static int g_nopts;

static void add_opt_a(char *s) {
    if (g_nopts >= MAX_OPTS + 8) fail(L"Too many JVM options.");
    g_opts[g_nopts].optionString = s;
    g_opts[g_nopts].extraInfo = NULL;
    g_nopts++;
}

static void add_opt_w(const wchar_t *w) {
    char *a = acp_from_w(w);
    if (!a) fail(L"The JVM option \"%ls\" contains characters Windows' code page can't represent.", w);
    add_opt_a(a);
}

/* -D<name>=<path>, using the short path if needed. */
static void add_path_prop(const wchar_t *name, const wchar_t *path) {
    wchar_t *safe = jvm_safe_path(path);
    if (!safe)
        fail(L"The folder \"%ls\" contains characters Java can't use here and has no short (8.3) name. "
             L"Install ftbtv in a folder with a plain name.", path);
    wchar_t *opt = wcat3(L"-D", name, L"=");
    wchar_t *full = wcat3(opt, safe, L"");
    add_opt_w(full);
    free(full); free(opt); free(safe);
}

/* Call with no exception pending (after ExceptionDescribe/ExceptionClear). */
static wchar_t *exception_text(JNIEnv *env, jthrowable t) {
    (*env)->ExceptionClear(env);
    jclass cls = (*env)->FindClass(env, "java/lang/Throwable");
    if (!cls) { (*env)->ExceptionClear(env); return wdup(L"(unknown exception)"); }
    jmethodID ts = (*env)->GetMethodID(env, cls, "toString", "()Ljava/lang/String;");
    jstring s = ts ? (jstring)(*env)->CallObjectMethod(env, t, ts) : NULL;
    if ((*env)->ExceptionCheck(env) || !s) { (*env)->ExceptionClear(env); return wdup(L"(unknown exception)"); }
    jsize n = (*env)->GetStringLength(env, s);
    const jchar *c = (*env)->GetStringChars(env, s, NULL);
    wchar_t *w = xmalloc(((size_t)n + 1) * sizeof(wchar_t));
    memcpy(w, c, (size_t)n * sizeof(wchar_t));
    (*env)->ReleaseStringChars(env, s, c);
    return w;
}

static DWORD WINAPI jvm_thread(LPVOID param) {
    Launch *L = param;
    wchar_t *runtime = wcat3(L->appdir, L"\\runtime", L"");
    wchar_t *bin = wcat3(runtime, L"\\bin", L"");
    wchar_t *jvm_dll = wcat3(bin, L"\\server\\jvm.dll", L"");

    /* jvm.dll's own imports (vcruntime140.dll, the api-ms-win-crt forwarders) live in runtime\bin. */
    SetDllDirectoryW(bin);
    add_dll_dir(bin);
    HMODULE jvm = LoadLibraryW(jvm_dll);
    if (!jvm) fail(L"Couldn't load the Java runtime %ls (error %lu). Reinstalling ftbtv should fix this.", jvm_dll, GetLastError());
    CreateJavaVM_t create = (CreateJavaVM_t)(void *)GetProcAddress(jvm, "JNI_CreateJavaVM");
    if (!create) fail(L"%ls has no JNI_CreateJavaVM.", jvm_dll);

    /* classpath: absolute, ';'-separated */
    size_t cplen = 1;
    for (int i = 0; i < L->cfg.n_classpath; i++) cplen += wcslen(L->appdir) + wcslen(L->cfg.classpath[i]) + 2;
    wchar_t *cp = xmalloc(cplen * sizeof(wchar_t));
    for (int i = 0; i < L->cfg.n_classpath; i++) {
        if (i) wcscat(cp, L";");
        wcscat(cp, L->appdir);
        wcscat(cp, L"\\");
        wcscat(cp, L->cfg.classpath[i]);
    }
    wchar_t *safe_appdir = jvm_safe_path(L->appdir);
    if (!safe_appdir)
        fail(L"The folder \"%ls\" contains characters Java can't use here and has no short (8.3) name. "
             L"Install ftbtv in a folder with a plain name.", L->appdir);
    if (wcscmp(safe_appdir, L->appdir)) {
        /* rebuild the classpath on the short path */
        cp[0] = 0;
        size_t need = 1;
        for (int i = 0; i < L->cfg.n_classpath; i++) need += wcslen(safe_appdir) + wcslen(L->cfg.classpath[i]) + 2;
        free(cp);
        cp = xmalloc(need * sizeof(wchar_t));
        for (int i = 0; i < L->cfg.n_classpath; i++) {
            if (i) wcscat(cp, L";");
            wcscat(cp, safe_appdir);
            wcscat(cp, L"\\");
            wcscat(cp, L->cfg.classpath[i]);
        }
    }

    g_nopts = 0;
    add_opt_a("vfprintf");
    g_opts[g_nopts - 1].extraInfo = (void *)jvm_vfprintf;
    wchar_t *cpopt = wcat3(L"-Djava.class.path=", cp, L"");
    add_opt_w(cpopt);
    add_path_prop(L"ftbtv.home", L->appdir);
    wchar_t *mpvdir = wcat3(L->appdir, L"\\mpv", L"");
    add_path_prop(L"ftbtv.mpvDir", mpvdir);
    add_path_prop(L"ftbtv.launcher", L->exe);
    /* libmpv renders into a heavyweight AWT Canvas: AWT must not erase it (flashes over the video on resize). */
    add_opt_a("-Dsun.awt.noerasebackground=true");
    wchar_t *lad = local_appdata();
    wchar_t *safe_lad = lad ? jvm_safe_path(lad) : NULL;
    if (safe_lad) {
        wchar_t *ef = wcat3(L"-XX:ErrorFile=", safe_lad, L"\\" APP_DIR L"\\logs\\hs_err_pid%p.log");
        add_opt_w(ef);
        free(ef);
    }
    free(safe_lad);
    free(lad);
    char *mainA = utf8_from_w(L->cfg.main);
    char cmdprop[1024];
    _snprintf(cmdprop, sizeof cmdprop, "-Dsun.java.command=%s", mainA);
    cmdprop[sizeof cmdprop - 1] = 0;
    add_opt_a(_strdup(cmdprop));
    add_opt_a("-Dsun.java.launcher=SUN_STANDARD");
    for (int i = 0; i < L->cfg.n_jvm; i++) add_opt_w(L->cfg.jvm[i]);

    for (int i = 0; i < g_nopts; i++) {
        if (!strcmp(g_opts[i].optionString, "vfprintf")) continue;
        logf("jvm option: %s", g_opts[i].optionString);
    }

    JavaVMInitArgs args;
    args.version = JNI_VERSION_1_8;
    args.nOptions = g_nopts;
    args.options = g_opts;
    args.ignoreUnrecognized = JNI_FALSE;
    JavaVM *vm = NULL;
    JNIEnv *env = NULL;
    logf("creating JVM");
    jint rc = create(&vm, (void **)&env, &args);
    if (rc != JNI_OK) fail(L"The Java runtime failed to start (JNI_CreateJavaVM returned %d).", (int)rc);
    logf("JVM created");

    /* main class: dots → slashes for FindClass */
    for (char *p = mainA; *p; p++)
        if (*p == '.') *p = '/';
    jclass mainClass = (*env)->FindClass(env, mainA);
    if (!mainClass) {
        jthrowable t = (*env)->ExceptionOccurred(env);
        (*env)->ExceptionDescribe(env); /* prints the stack trace to stderr (the log) and clears it */
        wchar_t *why = t ? exception_text(env, t) : wdup(L"");
        fail(L"Couldn't find the main class %ls.\n%ls", L->cfg.main, why);
    }
    jmethodID mainId = (*env)->GetStaticMethodID(env, mainClass, "main", "([Ljava/lang/String;)V");
    if (!mainId) {
        (*env)->ExceptionDescribe(env);
        fail(L"%ls has no public static void main(String[]).", L->cfg.main);
    }
    jclass stringClass = (*env)->FindClass(env, "java/lang/String");
    int nargs = L->cfg.n_args + L->n_user_args;
    jobjectArray jargs = (*env)->NewObjectArray(env, nargs, stringClass, NULL);
    for (int i = 0; i < nargs; i++) {
        const wchar_t *a = i < L->cfg.n_args ? L->cfg.args[i] : L->user_args[i - L->cfg.n_args];
        jstring s = (*env)->NewString(env, (const jchar *)a, (jsize)wcslen(a));
        (*env)->SetObjectArrayElement(env, jargs, i, s);
        (*env)->DeleteLocalRef(env, s);
    }
    logf("calling %s.main (%d args)", mainA, nargs);
    (*env)->CallStaticVoidMethod(env, mainClass, mainId, jargs);
    L->exit_code = 0;
    if ((*env)->ExceptionCheck(env)) {
        jthrowable t = (*env)->ExceptionOccurred(env);
        (*env)->ExceptionDescribe(env); /* prints the stack trace to stderr (the log) and clears it */
        wchar_t *why = exception_text(env, t);
        char *u = utf8_from_w(why);
        logf("main threw: %s", u);
        free(u);
        L->exit_code = 1;
        wchar_t msg[2048];
        _snwprintf(msg, 2048, L"ftbtv stopped because of an error:\n\n%ls\n\nDetails are in:\n%ls", why,
                   g_log_path ? g_log_path : L"(no log file)");
        msg[2047] = 0;
        MessageBoxW(NULL, msg, APP_NAME, MB_ICONERROR | MB_OK | MB_SETFOREGROUND);
    }
    logf("main returned; waiting for non-daemon threads (DestroyJavaVM)");
    /* Like the java launcher: detach-and-destroy waits for every non-daemon thread (e.g. the AWT event thread). */
    (*vm)->DetachCurrentThread(vm);
    (*vm)->DestroyJavaVM(vm);
    logf("JVM destroyed, exit code %d", L->exit_code);
    return (DWORD)L->exit_code;
}

/* ---------- entry ------------------------------------------------------------------------------------------------ */

int WINAPI WinMain(HINSTANCE inst, HINSTANCE prev, LPSTR cmd, int show) {
    (void)inst; (void)prev; (void)cmd; (void)show;
    restrict_dll_search();
    InitializeCriticalSection(&g_log_lock);

    /* Taskbar identity: must happen before any window exists. Loaded dynamically (shell32, Windows 7+). */
    HMODULE shell32 = LoadLibraryW(L"shell32.dll");
    SetAumid_t set_aumid = shell32 ? (SetAumid_t)(void *)GetProcAddress(shell32, "SetCurrentProcessExplicitAppUserModelID") : NULL;
    HRESULT aumid_hr = set_aumid ? set_aumid(AUMID) : E_NOTIMPL;

    int argc = 0;
    wchar_t **argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    Launch *L = xmalloc(sizeof *L);
    L->user_args = xmalloc(sizeof(wchar_t *) * (size_t)(argc + 1));
    BOOL console = FALSE;
    wchar_t env[8];
    if (GetEnvironmentVariableW(L"FTBTV_CONSOLE", env, 8) && env[0] && env[0] != L'0') console = TRUE;
    for (int i = 1; i < argc; i++) {
        if (!wcscmp(argv[i], L"--console")) console = TRUE;
        else L->user_args[L->n_user_args++] = argv[i];
    }

    open_log();
    if (console) open_console();
    /* Java's System.out/err use the process std handles: point them at the console or the log. */
    HANDLE out = console && g_console != INVALID_HANDLE_VALUE ? g_console : g_log;
    if (out != INVALID_HANDLE_VALUE) {
        SetStdHandle(STD_OUTPUT_HANDLE, out);
        SetStdHandle(STD_ERROR_HANDLE, out);
        redirect_crt(out);
    }

    wchar_t exe[32768];
    DWORD n = GetModuleFileNameW(NULL, exe, 32768);
    if (n == 0 || n >= 32768) fail(L"GetModuleFileName failed (error %lu).", GetLastError());
    L->exe = wdup(exe);
    wchar_t *slash = wcsrchr(exe, L'\\');
    if (slash) *slash = 0;
    L->appdir = wdup(exe);
    set_library_paths(L->appdir);

    char *u = utf8_from_w(L->appdir);
    logf("ftbtv launcher " FTBTV_LAUNCHER_VERSION_STR " starting in %s (console=%d, aumid hr=0x%08lx)", u, console,
         (unsigned long)aumid_hr);
    free(u);

    /* Held for the process lifetime: the installer checks it before replacing files. */
    CreateMutexW(NULL, FALSE, RUNNING_MUTEX);

    wchar_t *cfg = wcat3(L->appdir, L"\\app\\ftbtv.cfg", L"");
    read_config(cfg, L->appdir, &L->cfg);
    if (L->cfg.version) {
        u = utf8_from_w(L->cfg.version);
        logf("app version %s", u);
        free(u);
    }

    /* Like java.exe: run the JVM on a fresh thread with a known stack size; the primary thread just waits. */
    HANDLE t = CreateThread(NULL, JVM_THREAD_STACK, jvm_thread, L, STACK_SIZE_PARAM_IS_A_RESERVATION, NULL);
    if (!t) fail(L"CreateThread failed (error %lu).", GetLastError());
    WaitForSingleObject(t, INFINITE);
    DWORD code = 1;
    GetExitCodeThread(t, &code);
    logf("exiting with %lu", code);
    return (int)code;
}
