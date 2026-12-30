; Builds the Windows installer from build\app\Copyfruit. Pass the version as /DVersion=<version>.

[Setup]
AppId={{6E0D8E0B-5B0B-4E53-9C0B-6B7A0C2C6F41}
AppName=Copyfruit
AppVersion={#Version}
AppPublisher=Trenton Taylor
AppPublisherURL=https://github.com/bradley-t-t/copyfruit
DefaultDirName={autopf}\Copyfruit
DisableDirPage=yes
DisableProgramGroupPage=yes
DisableReadyPage=yes
; Into the user's own folder, so nobody needs an administrator.
PrivilegesRequired=lowest
MinVersion=10.0
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
CloseApplications=no
WizardStyle=modern
SetupIconFile=..\design\Copyfruit.ico
UninstallDisplayIcon={app}\Copyfruit.exe
OutputDir=..\build\app
OutputBaseFilename=Copyfruit-windows-setup
Compression=lzma2
SolidCompression=yes

[InstallDelete]
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "..\build\app\Copyfruit\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\Copyfruit"; Filename: "{app}\Copyfruit.exe"

[Run]
; Other devices can connect only through a firewall rule, which takes an approval. A user who cannot
; give one is not asked: the window then starts with typing a code, which needs no rule.
Filename: "{app}\copyfruit-cli.exe"; Parameters: "allow"; Flags: runhidden; Check: IsAdministrator; StatusMsg: "Allowing your other devices to connect..."
Filename: "{app}\Copyfruit.exe"; Flags: nowait runasoriginaluser

[UninstallRun]
Filename: "{app}\copyfruit-cli.exe"; Parameters: "uninstall"; Flags: runhidden; RunOnceId: "Stop"
Filename: "{sys}\taskkill.exe"; Parameters: "/F /IM Copyfruit.exe"; Flags: runhidden; RunOnceId: "Close"
Filename: "{app}\copyfruit-cli.exe"; Parameters: "disallow"; Flags: runhidden; RunOnceId: "Firewall"

[Code]
const
  Earlier = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{6E0D8E0B-5B0B-4E53-9C0B-6B7A0C2C6F41}_is1';

{ Whether the user could approve something as an administrator. Setup itself never runs as one, so
  IsAdmin does not tell. }
function IsAdministrator: Boolean;
var
  Code: Integer;
begin
  Result := Exec(ExpandConstant('{cmd}'), '/c whoami /groups | find "S-1-5-32-544"', '', SW_HIDE, ewWaitUntilTerminated, Code) and (Code = 0);
end;

{ Up to 0.6.0 Copyfruit was installed for the whole computer. That copy goes first, or there would be
  two. The pairing is in the user's own folder and stays. }
function RemoveEarlier: Boolean;
var
  Uninstaller: String;
  Code, Attempt: Integer;
begin
  Result := True;
  if not RegQueryStringValue(HKLM64, Earlier, 'UninstallString', Uninstaller) then Exit;
  ShellExec('runas', RemoveQuotes(Uninstaller), '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE, ewWaitUntilTerminated, Code);
  for Attempt := 1 to 20 do
  begin
    Result := not RegKeyExists(HKLM64, Earlier);
    if Result then Exit;
    Sleep(500);
  end;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Result := '';
  if not RemoveEarlier then
  begin
    Result := 'An administrator installed the Copyfruit that is on this PC. Approve its removal once, and later updates need no approval. Your devices stay connected.';
    Exit;
  end;
  { Windows cannot replace a program that is still running. }
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /IM Copyfruit.exe', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Sleep(500);
end;
