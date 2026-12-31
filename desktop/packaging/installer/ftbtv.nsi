; ftbtv for Windows: per-user installer (no admin prompt). Built by desktop/packaging/build-installer.sh, which passes:
;   PAYLOAD       staged install tree (ftbtv-app.exe, ftbtv.ico, app\, runtime\, mpv\, licenses\)
;   ASSETS        dir with ftbtv.ico, wizard.bmp, header.bmp
;   PLUGINS       dir with ftbtvlnk.dll (sets the AppUserModelID on shortcuts)
;   VERSION_NAME  e.g. 1.0.0          VERSION_CODE  e.g. 1
;   VI_VERSION    four-part numeric version for the PE version resource, e.g. 1.0.0.1
;   OUTFILE       output path
;   WEBSITE       optional: the project page, shown in Settings > Apps (URLInfoAbout)
;
; Command line:
;   /S                silent install (used by the in-app updater)
;   /RELAUNCH         with /S: start ftbtv when the install has finished
;   /D=<dir>          install dir (NSIS standard; must be last)
; The uninstaller (uninstall.exe) accepts /S; silent uninstalls keep the user's settings.

Unicode true
Target amd64-unicode
ManifestDPIAware true
ManifestSupportedOS all
RequestExecutionLevel user
SetCompressor /SOLID lzma
SetCompressorDictSize 64
AllowSkipFiles off
SetOverwrite on
CRCCheck on

; APP_NAME is what people see; the rest identifies the app to Windows. APP_ID names the install, data and Start menu
; folders and the registry keys, APP_EXE the process. AUMID, RUNNING_MUTEX and APP_ID must match launcher/ftbtv.c and
; DesktopPaths.APP_DIR_NAME. Never change them: an update would then install a second copy next to the old one.
!define APP_NAME "ftbtv"
!define APP_ID "ftbtv-app"
!define APP_EXE "ftbtv-app.exe"
!define PUBLISHER "ftbtv contributors"
!define AUMID "app.ftbtv.desktop"
!define RUNNING_MUTEX "app.ftbtv.desktop.running"
!define UNINST_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\${APP_ID}"
!define APP_KEY "Software\${APP_ID}"

!addplugindir /amd64-unicode "${PLUGINS}"

Name "${APP_NAME}"
OutFile "${OUTFILE}"
InstallDir "$LOCALAPPDATA\Programs\${APP_ID}"
InstallDirRegKey HKCU "${APP_KEY}" "InstallDir"
BrandingText "${APP_NAME} ${VERSION_NAME}"
ShowInstDetails nevershow
ShowUninstDetails nevershow

VIProductVersion "${VI_VERSION}"
VIFileVersion "${VI_VERSION}"
VIAddVersionKey /LANG=1033 "ProductName" "${APP_NAME}"
VIAddVersionKey /LANG=1033 "CompanyName" "${PUBLISHER}"
VIAddVersionKey /LANG=1033 "FileDescription" "${APP_NAME} installer"
VIAddVersionKey /LANG=1033 "FileVersion" "${VERSION_NAME} (${VERSION_CODE})"
VIAddVersionKey /LANG=1033 "ProductVersion" "${VERSION_NAME} (${VERSION_CODE})"
VIAddVersionKey /LANG=1033 "LegalCopyright" "${PUBLISHER}, GPL-3.0"
VIAddVersionKey /LANG=1033 "OriginalFilename" "ftbtv-windows-${VERSION_CODE}-${VERSION_NAME}.exe"

!include MUI2.nsh
!include LogicLib.nsh
!include FileFunc.nsh

; ---- UI ------------------------------------------------------------------------------------------------------------
!define MUI_ICON "${ASSETS}\ftbtv.ico"
!define MUI_UNICON "${ASSETS}\ftbtv.ico"
!define MUI_WELCOMEFINISHPAGE_BITMAP "${ASSETS}\wizard.bmp"
!define MUI_UNWELCOMEFINISHPAGE_BITMAP "${ASSETS}\wizard.bmp"
!define MUI_HEADERIMAGE
!define MUI_HEADERIMAGE_RIGHT
!define MUI_HEADERIMAGE_BITMAP "${ASSETS}\header.bmp"
!define MUI_HEADERIMAGE_UNBITMAP "${ASSETS}\header.bmp"
!define MUI_ABORTWARNING

!define MUI_WELCOMEPAGE_TITLE "Install ${APP_NAME}"
!define MUI_WELCOMEPAGE_TEXT "This will install ${APP_NAME} ${VERSION_NAME} for your Windows account (no administrator rights needed).$\r$\n$\r$\nIf ${APP_NAME} is already installed it will be updated; your settings and sign-in are kept.$\r$\n$\r$\n$_CLICK"
!insertmacro MUI_PAGE_WELCOME
!define MUI_PAGE_CUSTOMFUNCTION_PRE SkipDirectoryOnUpgrade
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "$INSTDIR\${APP_EXE}"
!define MUI_FINISHPAGE_RUN_TEXT "Launch ${APP_NAME}"
!define MUI_FINISHPAGE_SHOWREADME ""
!define MUI_FINISHPAGE_SHOWREADME_TEXT "Create a desktop shortcut"
!define MUI_FINISHPAGE_SHOWREADME_FUNCTION CreateDesktopShortcut
!insertmacro MUI_PAGE_FINISH

!define MUI_COMPONENTSPAGE_NODESC
!define MUI_PAGE_HEADER_TEXT "Uninstall ${APP_NAME}"
!define MUI_PAGE_HEADER_SUBTEXT "Remove ${APP_NAME} from this computer."
!define MUI_COMPONENTSPAGE_TEXT_TOP "${APP_NAME} will be removed from $INSTDIR. Your settings and sign-in are kept (so a reinstall picks up where you left off) unless you tick the box below."
!define MUI_COMPONENTSPAGE_TEXT_COMPLIST "Remove:"
!insertmacro MUI_UNPAGE_COMPONENTS
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "English"

; ---- shared helpers ------------------------------------------------------------------------------------------------
; Waits up to ~5 s for a running ftbtv (it holds the named mutex) to exit, then terminates it. In interactive mode the
; user is asked first and can cancel.
!macro CLOSE_RUNNING_FN PREFIX
Function ${PREFIX}CloseRunning
  Push $0
  Push $1
  StrCpy $1 0
  ${Do}
    System::Call 'kernel32::OpenMutexW(i 0x00100000, i 0, w "${RUNNING_MUTEX}") p.r0'
    ${If} $0 P= 0
      ${Break}
    ${EndIf}
    System::Call 'kernel32::CloseHandle(p r0)'
    ${If} $1 = 0
      DetailPrint "Waiting for ${APP_NAME} to close..."
    ${ElseIf} $1 = 10
      ${IfNot} ${Silent}
        MessageBox MB_OKCANCEL|MB_ICONINFORMATION "${APP_NAME} is still running. Click OK to close it and continue, or Cancel to stop." /SD IDOK IDOK +2
        Quit
      ${EndIf}
      DetailPrint "Closing ${APP_NAME}..."
      ReadEnvStr $0 USERNAME
      nsExec::Exec '"$SYSDIR\taskkill.exe" /F /IM ${APP_EXE} /FI "USERNAME eq $0"'
      Pop $0
      ${If} $0 != 0   ; e.g. a taskkill without /FI support: a non-admin can only end their own processes anyway
        nsExec::Exec '"$SYSDIR\taskkill.exe" /F /IM ${APP_EXE}'
        Pop $0
      ${EndIf}
    ${ElseIf} $1 > 30
      MessageBox MB_OK|MB_ICONSTOP "${APP_NAME} is still running and couldn't be closed. Close it and try again." /SD IDOK
      Quit
    ${EndIf}
    Sleep 500
    IntOp $1 $1 + 1
  ${Loop}
  Pop $1
  Pop $0
FunctionEnd
!macroend
!insertmacro CLOSE_RUNNING_FN ""
!insertmacro CLOSE_RUNNING_FN "un."

; ---- install -------------------------------------------------------------------------------------------------------
Var Upgrade

Function .onInit
  StrCpy $Upgrade 0
  ReadRegStr $0 HKCU "${APP_KEY}" "InstallDir"
  ${If} $0 != ""
  ${AndIf} ${FileExists} "$0\${APP_EXE}"
    StrCpy $Upgrade 1
  ${EndIf}
FunctionEnd

Function SkipDirectoryOnUpgrade
  ${If} $Upgrade = 1
    Abort
  ${EndIf}
FunctionEnd

; The desktop shortcut's path is kept in the registry, so an update refreshes and the uninstaller deletes only our own.
; Another program's shortcut with the same name is left alone: ours is then called "ftbtv (2)".
Function CreateDesktopShortcut
  Push $1
  ReadRegStr $1 HKCU "${APP_KEY}" "DesktopShortcut"
  ${If} $1 == ""
    StrCpy $1 "$DESKTOP\${APP_NAME}.lnk"
    ${If} ${FileExists} "$1"
    ${OrIf} ${FileExists} "$SMPROGRAMS\${APP_NAME}.lnk"
      StrCpy $1 "$DESKTOP\${APP_NAME} (2).lnk"
    ${EndIf}
  ${EndIf}
  SetOutPath "$INSTDIR"
  CreateShortcut "$1" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\${APP_EXE}" 0
  ftbtvlnk::SetAumid "$1" "${AUMID}"
  Pop $0
  WriteRegStr HKCU "${APP_KEY}" "DesktopShortcut" "$1"
  Pop $1
FunctionEnd

Section "${APP_NAME}" SecMain
  SectionIn RO

  ; The folders below are replaced wholesale: never do that in a folder that belongs to something else.
  ${IfNot} ${FileExists} "$INSTDIR\${APP_EXE}"
    ${If} ${FileExists} "$INSTDIR\app\*.*"
    ${OrIf} ${FileExists} "$INSTDIR\runtime\*.*"
    ${OrIf} ${FileExists} "$INSTDIR\mpv\*.*"
      MessageBox MB_OK|MB_ICONSTOP "$INSTDIR already contains another program. Run the installer again and choose an empty folder." /SD IDOK
      SetErrorLevel 2
      Quit
    ${EndIf}
  ${EndIf}

  Call CloseRunning

  ; Replace the program files wholesale (jar names change between versions). User data lives elsewhere
  ; (%APPDATA%\ftbtv-app, %LOCALAPPDATA%\ftbtv-app) and is never touched here.
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
  RMDir /r "$INSTDIR\mpv"
  RMDir /r "$INSTDIR\licenses"

  SetOutPath "$INSTDIR"
  File "${PAYLOAD}\${APP_EXE}"
  File "${PAYLOAD}\ftbtv.ico"
  File /r "${PAYLOAD}\app"
  File /r "${PAYLOAD}\runtime"
  File /r "${PAYLOAD}\mpv"
  File /r "${PAYLOAD}\licenses"
  WriteUninstaller "$INSTDIR\uninstall.exe"

  SetOutPath "$INSTDIR"
  CreateDirectory "$SMPROGRAMS\${APP_ID}"   ; Windows 10/11 show a folder with one shortcut as just the shortcut
  CreateShortcut "$SMPROGRAMS\${APP_ID}\${APP_NAME}.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\${APP_EXE}" 0 SW_SHOWNORMAL "" "${APP_NAME}"
  ftbtvlnk::SetAumid "$SMPROGRAMS\${APP_ID}\${APP_NAME}.lnk" "${AUMID}"
  Pop $0
  DetailPrint "Start menu shortcut AppUserModelID: $0"
  WriteRegStr HKCU "${APP_KEY}" "ShortcutAumidResult" "$0"   ; "ok" or the failing step (diagnostics)
  ReadRegStr $0 HKCU "${APP_KEY}" "DesktopShortcut"
  ${If} $0 != ""
  ${AndIf} ${FileExists} "$0"
    Call CreateDesktopShortcut   ; refresh it (the install dir may have moved)
  ${EndIf}

  WriteRegStr HKCU "${APP_KEY}" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "${APP_KEY}" "VersionName" "${VERSION_NAME}"
  WriteRegDWORD HKCU "${APP_KEY}" "VersionCode" ${VERSION_CODE}

  WriteRegStr HKCU "${UNINST_KEY}" "DisplayName" "${APP_NAME}"
  WriteRegStr HKCU "${UNINST_KEY}" "DisplayIcon" "$INSTDIR\${APP_EXE},0"
  WriteRegStr HKCU "${UNINST_KEY}" "DisplayVersion" "${VERSION_NAME}"
  WriteRegStr HKCU "${UNINST_KEY}" "Publisher" "${PUBLISHER}"
  !ifdef WEBSITE
    WriteRegStr HKCU "${UNINST_KEY}" "URLInfoAbout" "${WEBSITE}"
  !else
    DeleteRegValue HKCU "${UNINST_KEY}" "URLInfoAbout"
  !endif
  WriteRegStr HKCU "${UNINST_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINST_KEY}" "UninstallString" '"$INSTDIR\uninstall.exe"'
  WriteRegStr HKCU "${UNINST_KEY}" "QuietUninstallString" '"$INSTDIR\uninstall.exe" /S'
  WriteRegDWORD HKCU "${UNINST_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINST_KEY}" "NoRepair" 1
  ${GetSize} "$INSTDIR" "/S=0K" $0 $1 $2
  IntFmt $0 "0x%08X" $0
  WriteRegDWORD HKCU "${UNINST_KEY}" "EstimatedSize" "$0"
SectionEnd

Function .onInstSuccess
  ${If} ${Silent}
    ${GetParameters} $0
    ClearErrors
    ${GetOptions} $0 "/RELAUNCH" $1
    ${IfNot} ${Errors}
      SetOutPath "$INSTDIR"
      Exec '"$INSTDIR\${APP_EXE}"'
    ${EndIf}
  ${EndIf}
FunctionEnd

; ---- uninstall -----------------------------------------------------------------------------------------------------
Section "un.${APP_NAME} (program files and shortcuts)" SecUnMain
  SectionIn RO
  Call un.CloseRunning
  Delete "$SMPROGRAMS\${APP_ID}\${APP_NAME}.lnk"
  RMDir "$SMPROGRAMS\${APP_ID}"
  ReadRegStr $0 HKCU "${APP_KEY}" "DesktopShortcut"
  ${If} $0 != ""
    Delete "$0"
  ${EndIf}
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
  RMDir /r "$INSTDIR\mpv"
  RMDir /r "$INSTDIR\licenses"
  Delete "$INSTDIR\${APP_EXE}"
  Delete "$INSTDIR\ftbtv.ico"
  Delete "$INSTDIR\uninstall.exe"
  RMDir "$INSTDIR"   ; only if empty: never deletes anything we didn't put there
  DeleteRegKey HKCU "${UNINST_KEY}"
  DeleteRegKey HKCU "${APP_KEY}"
SectionEnd

Section /o "un.Also remove my settings and sign-in" SecUnData
  RMDir /r "$APPDATA\${APP_ID}"
  RMDir /r "$LOCALAPPDATA\${APP_ID}"
SectionEnd
