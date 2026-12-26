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
PrivilegesRequired=admin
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
; A firewall prompt that was once dismissed leaves a rule that blocks, and blocking wins.
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=all program=""{app}\Copyfruit.exe"""; Flags: runhidden; StatusMsg: "Allowing your other devices to connect..."
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall add rule name=""Copyfruit"" dir=in action=allow program=""{app}\Copyfruit.exe"" profile=any remoteip=localsubnet"; Flags: runhidden
Filename: "{app}\Copyfruit.exe"; Flags: nowait runasoriginaluser

[UninstallRun]
Filename: "{app}\copyfruit-cli.exe"; Parameters: "uninstall"; Flags: runhidden; RunOnceId: "Stop"
Filename: "{sys}\taskkill.exe"; Parameters: "/F /IM Copyfruit.exe"; Flags: runhidden; RunOnceId: "Close"
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=all program=""{app}\Copyfruit.exe"""; Flags: runhidden; RunOnceId: "Firewall"

[Code]
{ Windows cannot replace a program that is still running. }
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /IM Copyfruit.exe', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Sleep(500);
  Result := '';
end;
