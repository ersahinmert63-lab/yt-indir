#define MyAppName "YT İndir"
#define MyAppVersion "1.0.0"
#define MyAppExeName "YTIndir.exe"

[Setup]
AppId={{8F9D4A61-3E4B-4C7A-9E21-7C1D5F0B2A44}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher=Mert
DefaultDirName={localappdata}\YT Indir
DefaultGroupName={#MyAppName}
PrivilegesRequired=lowest
OutputDir=..\..\dist
OutputBaseFilename=YT-Indir-Windows-Setup
SetupIconFile=..\app.ico
Compression=lzma2/fast
SolidCompression=yes
WizardStyle=modern
DisableProgramGroupPage=yes
UninstallDisplayIcon={app}\{#MyAppExeName}

[Languages]
Name: "turkish"; MessagesFile: "compiler:Languages\Turkish.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Masaüstü kısayolu oluştur"; GroupDescription: "Ek simgeler:"

[Files]
Source: "..\..\dist\YTIndir\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"
Name: "{group}\{#MyAppName}'i Kaldır"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "{#MyAppName}'i şimdi başlat"; Flags: nowait postinstall skipifsilent
