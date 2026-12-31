/*
 * ftbtvlnk.dll: a tiny NSIS plugin (amd64-unicode) that stamps a shortcut with System.AppUserModel.ID, so Start-menu
 * and pinned shortcuts group with the running ftbtv-app.exe (which calls SetCurrentProcessExplicitAppUserModelID with the
 * same id). NSIS's CreateShortcut can't set shell properties.
 *
 *   ftbtvlnk::SetAumid "<path to .lnk>" "app.ftbtv.desktop"
 *   Pop $0   ; "ok" or "error 0x<HRESULT> <step>"
 *
 * Built by build-installer.sh with zig cc -target x86_64-windows-gnu -shared.
 */
#define WIN32_LEAN_AND_MEAN
#define UNICODE
#define _UNICODE
#define COBJMACROS
#define INITGUID
#include <windows.h>
#include <objbase.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <propsys.h>
#include <propkey.h>
#include <stdio.h>

/* NSIS plugin API (pluginapi.h, zlib licence), reduced to what we use. */
typedef struct _stack_t {
    struct _stack_t *next;
    WCHAR text[1];
} stack_t;

typedef struct {
    void *exec_flags;
    int(__stdcall *ExecuteCodeSegment)(int, HWND);
    void(__stdcall *validate_filename)(WCHAR *);
    int(__stdcall *RegisterPluginCallback)(HMODULE, void *);
} extra_parameters;

/* PKEY_AppUserModel_ID = {9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3}, 5 (defined here so we don't depend on propkey.h's
   initialisation mode). */
static const PROPERTYKEY kAumidKey = {{0x9F4C2855, 0x9F79, 0x4B39, {0xA8, 0xD0, 0xE1, 0xD4, 0x2D, 0xE1, 0xD5, 0xF3}}, 5};

static int pop(stack_t **top, WCHAR *out, int size) {
    if (!top || !*top) return 0;
    stack_t *t = *top;
    lstrcpynW(out, t->text, size);
    *top = t->next;
    GlobalFree((HGLOBAL)t);
    return 1;
}

static void push(stack_t **top, const WCHAR *s, int size) {
    if (!top) return;
    stack_t *t = (stack_t *)GlobalAlloc(GPTR, sizeof(stack_t) + (size_t)size * sizeof(WCHAR));
    if (!t) return;
    lstrcpynW(t->text, s, size);
    t->next = *top;
    *top = t;
}

static HRESULT set_aumid(const WCHAR *lnk, const WCHAR *aumid, const char **step) {
    IShellLinkW *link = NULL;
    IPersistFile *file = NULL;
    IPropertyStore *store = NULL;
    HRESULT hr;
    *step = "CoCreateInstance";
    hr = CoCreateInstance(&CLSID_ShellLink, NULL, CLSCTX_INPROC_SERVER, &IID_IShellLinkW, (void **)&link);
    if (FAILED(hr)) goto done;
    *step = "QueryInterface(IPersistFile)";
    hr = IShellLinkW_QueryInterface(link, &IID_IPersistFile, (void **)&file);
    if (FAILED(hr)) goto done;
    *step = "Load";
    hr = IPersistFile_Load(file, lnk, STGM_READWRITE);
    if (FAILED(hr)) goto done;
    *step = "QueryInterface(IPropertyStore)";
    hr = IShellLinkW_QueryInterface(link, &IID_IPropertyStore, (void **)&store);
    if (FAILED(hr)) goto done;
    PROPVARIANT pv;
    ZeroMemory(&pv, sizeof pv);
    pv.vt = VT_LPWSTR;
    pv.pwszVal = (LPWSTR)aumid;
    *step = "SetValue";
    hr = IPropertyStore_SetValue(store, &kAumidKey, &pv);
    if (FAILED(hr)) goto done;
    *step = "Commit";
    hr = IPropertyStore_Commit(store);
    if (FAILED(hr)) goto done;
    *step = "Save";
    hr = IPersistFile_Save(file, lnk, TRUE);
done:
    if (store) IPropertyStore_Release(store);
    if (file) IPersistFile_Release(file);
    if (link) IShellLinkW_Release(link);
    return hr;
}

__declspec(dllexport) void __cdecl SetAumid(HWND parent, int string_size, WCHAR *variables, stack_t **stacktop,
                                            extra_parameters *extra) {
    (void)parent; (void)variables; (void)extra;
    WCHAR lnk[MAX_PATH * 4], aumid[256], result[128];
    if (!pop(stacktop, lnk, MAX_PATH * 4) || !pop(stacktop, aumid, 256)) {
        push(stacktop, L"error missing arguments", string_size);
        return;
    }
    HRESULT init = CoInitializeEx(NULL, COINIT_APARTMENTTHREADED);
    const char *step = "";
    HRESULT hr = set_aumid(lnk, aumid, &step);
    if (SUCCEEDED(init)) CoUninitialize();
    if (SUCCEEDED(hr)) lstrcpyW(result, L"ok");
    else wsprintfW(result, L"error 0x%08lx %hs", (unsigned long)hr, step);
    push(stacktop, result, string_size);
}

BOOL WINAPI DllMain(HINSTANCE inst, DWORD reason, LPVOID reserved) {
    (void)inst; (void)reason; (void)reserved;
    return TRUE;
}
