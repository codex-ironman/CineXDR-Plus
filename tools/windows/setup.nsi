; CineXDR's Windows setup: for the one who installs it, no administrator needed.
; Into %LOCALAPPDATA%\Programs\CineXDR, where the app can also put its own updates.
; Built on a Mac by tools/windows-setup.sh:  makensis -DVERSION=... -DAPPDIR=... -DOUT=... setup.nsi
Unicode true
!include "MUI2.nsh"

Name "CineXDR"
OutFile "${OUT}"
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\CineXDR"
InstallDirRegKey HKCU "Software\CineXDR" "InstallDir"
SetCompressor /SOLID lzma
BrandingText "CineXDR ${VERSION}"
VIProductVersion "${NUMERIC}.0"
VIAddVersionKey "ProductName" "CineXDR"
VIAddVersionKey "ProductVersion" "${VERSION}"
VIAddVersionKey "FileDescription" "CineXDR setup"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "LegalCopyright" "GPL-3.0"

!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\CineXDR.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Open CineXDR"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_COMPONENTS
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Section "CineXDR" Main
  SectionIn RO
  ; One open copy would hold its files: it is asked to close first.
  nsExec::Exec 'taskkill /IM CineXDR.exe'
  Sleep 800
  SetOutPath "$INSTDIR"
  File /r "${APPDIR}\*"
  WriteUninstaller "$INSTDIR\Uninstall CineXDR.exe"
  CreateShortcut "$SMPROGRAMS\CineXDR.lnk" "$INSTDIR\CineXDR.exe"
  WriteRegStr HKCU "Software\CineXDR" "InstallDir" "$INSTDIR"
  !define UNINST "Software\Microsoft\Windows\CurrentVersion\Uninstall\CineXDR"
  WriteRegStr HKCU "${UNINST}" "DisplayName" "CineXDR"
  WriteRegStr HKCU "${UNINST}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINST}" "Publisher" "codex-ironman"
  WriteRegStr HKCU "${UNINST}" "URLInfoAbout" "https://github.com/codex-ironman/cinexdr"
  WriteRegStr HKCU "${UNINST}" "HelpLink" "https://t.me/cinexdr"
  WriteRegStr HKCU "${UNINST}" "DisplayIcon" "$INSTDIR\CineXDR.exe"
  WriteRegStr HKCU "${UNINST}" "UninstallString" '"$INSTDIR\Uninstall CineXDR.exe"'
  WriteRegDWORD HKCU "${UNINST}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINST}" "NoRepair" 1
SectionEnd

Section "Shortcut on the desktop" Desk
  CreateShortcut "$DESKTOP\CineXDR.lnk" "$INSTDIR\CineXDR.exe"
SectionEnd

Section "Uninstall"
  nsExec::Exec 'taskkill /IM CineXDR.exe'
  Sleep 800
  Delete "$SMPROGRAMS\CineXDR.lnk"
  Delete "$DESKTOP\CineXDR.lnk"
  ; Only what setup put there: the folder may have been chosen with other things in it.
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
  Delete "$INSTDIR\CineXDR.exe"
  Delete "$INSTDIR\Uninstall CineXDR.exe"
  RMDir "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\CineXDR"
  DeleteRegKey HKCU "Software\CineXDR"
  DeleteRegKey HKCU "Software\Classes\cinexdr"
SectionEnd
