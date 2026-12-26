; =============================================================================
; Glory VPN — Custom Dark Neo-Glass Windows Installer (Inno Setup 6)
; Features:
; - Bespoke Glory VPN dark-navy (#060A14) + cyan (#22D3EE) + indigo (#6366F1) wizard theme
; - Custom dark-glass sidebar & header shield artwork
; - Persistent AppId for seamless in-place upgrades without uninstalling
; - Auto-terminates running GloryVPN.exe, sing-box.exe & xray.exe before upgrade/uninstall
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
SetupWindowTitle=Glory VPN {#AppVersion} — Setup
WelcomeLabel1=Glory VPN {#AppVersion}
WelcomeLabel2=Install Glory VPN for Windows (x64):%n%n  • Isolated Wintun TUN (full UDP for Discord Voice & Streaming)%n  • Smart Per-App & Per-Domain Split Tunneling%n  • Built-in Ad Blocker & Iranian Sites Auto-Bypass%n%nUpgrading over an existing installation preserves your subscription and settings automatically.
FinishedHeadingLabel=Glory VPN is Ready
FinishedLabelNoIcons=Glory VPN {#AppVersion} has been installed on your computer.
FinishedLabel=Glory VPN {#AppVersion} has been installed successfully. You can launch it now to connect.

[Tasks]
Name: "desktopicon"; Description: "Create a Glory VPN shortcut on the Desktop"; GroupDescription: "Shortcuts:"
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
Filename: "{app}\GloryVPN.exe"; Description: "Launch Glory VPN now"; Flags: nowait postinstall skipifsilent shellexec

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
var
  BgDark: TColor;
  SurfaceDark: TColor;
  CardDark: TColor;
  CyanAccent: TColor;
  TextPrimary: TColor;
  TextSecondary: TColor;
begin
  { Inno Setup uses BGR hex format ($00BBGGRR) matching Glory VPN Neo-Glass Dark Theme }
  BgDark := $00140A06;        { #060A14 }
  SurfaceDark := $0028150D;   { #0D1528 }
  CardDark := $00331B11;      { #111B33 }
  CyanAccent := $00EED322;    { #22D3EE }
  TextPrimary := $00FCFAF8;   { #F8FAFC }
  TextSecondary := $00E1D5CB; { #CBD5E1 }

  WizardForm.Color := BgDark;
  WizardForm.Font.Name := 'Segoe UI';
  WizardForm.Font.Color := TextPrimary;

  WizardForm.MainPanel.Color := SurfaceDark;
  WizardForm.WelcomePage.Color := BgDark;
  WizardForm.InnerPage.Color := BgDark;
  WizardForm.FinishedPage.Color := BgDark;
  WizardForm.SelectDirPage.Color := BgDark;
  WizardForm.SelectTasksPage.Color := BgDark;
  WizardForm.ReadyPage.Color := BgDark;
  WizardForm.InstallingPage.Color := BgDark;

  WizardForm.Bevel.Visible := False;
  WizardForm.Bevel1.Visible := False;

  { Welcome Page Typography }
  WizardForm.WelcomeLabel1.Font.Name := 'Segoe UI';
  WizardForm.WelcomeLabel1.Font.Size := 15;
  WizardForm.WelcomeLabel1.Font.Style := [fsBold];
  WizardForm.WelcomeLabel1.Font.Color := CyanAccent;
  WizardForm.WelcomeLabel2.Font.Color := TextSecondary;

  { Inner Header Typography }
  WizardForm.PageNameLabel.Font.Style := [fsBold];
  WizardForm.PageNameLabel.Font.Color := CyanAccent;
  WizardForm.PageDescriptionLabel.Font.Color := TextSecondary;

  { Directory & Tasks Pages }
  WizardForm.SelectDirLabel.Font.Color := TextPrimary;
  WizardForm.SelectDirBrowseLabel.Font.Color := TextSecondary;
  WizardForm.DiskSpaceLabel.Font.Color := CyanAccent;
  WizardForm.DirEdit.Color := CardDark;
  WizardForm.DirEdit.Font.Color := TextPrimary;

  WizardForm.SelectTasksLabel.Font.Color := TextPrimary;
  WizardForm.TasksList.Color := SurfaceDark;
  WizardForm.TasksList.Font.Color := TextPrimary;

  { Ready & Installing Pages }
  WizardForm.ReadyLabel.Font.Color := TextPrimary;
  WizardForm.ReadyMemo.Color := SurfaceDark;
  WizardForm.ReadyMemo.Font.Color := TextSecondary;
  WizardForm.StatusLabel.Font.Color := CyanAccent;
  WizardForm.FilenameLabel.Font.Color := TextSecondary;

  { Finished Page }
  WizardForm.FinishedHeadingLabel.Font.Style := [fsBold];
  WizardForm.FinishedHeadingLabel.Font.Size := 14;
  WizardForm.FinishedHeadingLabel.Font.Color := CyanAccent;
  WizardForm.FinishedLabel.Font.Color := TextSecondary;
  WizardForm.RunList.Color := BgDark;
  WizardForm.RunList.Font.Color := TextPrimary;
end;
