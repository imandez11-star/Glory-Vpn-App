; =============================================================================
; Glory VPN — Custom Branded Windows Installer (Inno Setup 6)
; Features:
; - Custom dark-indigo Glory VPN sidebar & header wizard artwork
; - Persistent AppId for seamless in-place upgrades without uninstalling
; - Auto-terminates running GloryVPN.exe, sing-box.exe & xray.exe before upgrade/uninstall
; - Bilingual English & Persian welcome messages, Desktop shortcut & Startup option
; =============================================================================

#ifndef AppVersion
  #define AppVersion "2.0.0"
#endif

#ifndef PublishDir
  #define PublishDir "..\publish-win-x64"
#endif

#ifndef OutputFileName
  #define OutputFileName "GloryVPN-Windows-x64-Setup"
#endif

[Setup]
AppId={{8E94C7B2-6F1D-4A8E-9C3A-2F7D8B1E4C90}
AppName=Glory VPN
AppVersion={#AppVersion}
AppVerName=Glory VPN {#AppVersion}
AppPublisher=Glory VPN
DefaultDirName={autopf}\Glory VPN
DefaultGroupName=Glory VPN
AllowNoIcons=yes
OutputDir=..\dist
OutputBaseFilename={#OutputFileName}
SetupIconFile=..\Assets\glory_vpn.ico
UninstallDisplayIcon={app}\GloryVPN.exe
WizardStyle=modern
WizardImageFile=wizard_sidebar.bmp
WizardSmallImageFile=wizard_header.bmp
WizardImageStretch=yes
Compression=lzma2/ultra64
SolidCompression=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=admin
UsedUserAreasWarning=no
CloseApplications=force
RestartApplications=no
DisableProgramGroupPage=yes

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Messages]
WelcomeLabel1=Welcome to Glory VPN Setup
WelcomeLabel2=Install Glory VPN {#AppVersion} for Windows (x64) powered by Xray-core v26 + Isolated Wintun TUN (full UDP for Discord Voice & Streaming) and Smart Per-App / Per-Domain Split Tunneling.%n%nUpgrading over an existing installation preserves your subscription and settings automatically.

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "startup"; Description: "Launch Glory VPN automatically when Windows starts"; GroupDescription: "Startup Options:"; Flags: unchecked

[Files]
Source: "{#PublishDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\Glory VPN"; Filename: "{app}\GloryVPN.exe"
Name: "{group}\Uninstall Glory VPN"; Filename: "{uninstallexe}"
Name: "{autodesktop}\Glory VPN"; Filename: "{app}\GloryVPN.exe"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "SOFTWARE\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "GloryVPN"; ValueData: """{app}\GloryVPN.exe"" --minimized"; Flags: uninsdeletevalue; Tasks: startup

[Run]
Filename: "{app}\GloryVPN.exe"; Description: "{cm:LaunchProgram,Glory VPN}"; Flags: nowait postinstall skipifsilent shellexec

[Code]
procedure StopRunningGloryProcesses();
var
  ResultCode: Integer;
begin
  Exec('taskkill.exe', '/F /IM sing-box.exe /T', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
  Exec('taskkill.exe', '/F /IM xray.exe /T', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
  Exec('taskkill.exe', '/F /IM GloryVPN.exe /T', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  StopRunningGloryProcesses();
  Result := '';
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usUninstall then
  begin
    StopRunningGloryProcesses();
  end;
end;

procedure InitializeWizard();
begin
  WizardForm.WelcomeLabel1.Font.Style := [fsBold];
  WizardForm.WelcomeLabel1.Font.Color := $004F46E5;
  WizardForm.PageNameLabel.Font.Style := [fsBold];
end;
