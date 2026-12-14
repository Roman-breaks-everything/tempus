$ErrorActionPreference = 'Stop'
$b   = 'C:\Users\Roman\android-build'
$p   = 'C:\Users\Roman\hourlimit'
$bt  = "$b\sdk\build-tools\36.1.0"
$jar = "$b\sdk\platforms\android-36\android.jar"
$env:JAVA_HOME = "$b\jdk\jdk-21.0.13.1+2"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
Set-Location $p

function Invoke-Step($name, [scriptblock]$cmd) {
    & $cmd
    if ($LASTEXITCODE -ne 0) { throw "$name failed with exit $LASTEXITCODE" }
}

Remove-Item -Recurse -Force out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force out\classes, out\dex | Out-Null

New-Item -ItemType Directory -Force out\gen | Out-Null
Invoke-Step 'aapt2 compile' { & "$bt\aapt2.exe" compile --dir res -o out\res.zip }
Invoke-Step 'aapt2 link' { & "$bt\aapt2.exe" link -o out\base.apk -I $jar --manifest AndroidManifest.xml -R out\res.zip --java out\gen --auto-add-overlay }
$srcs = Get-ChildItem -Recurse src, out\gen -Filter *.java | ForEach-Object { $_.FullName }
Invoke-Step 'javac' { & javac --release 17 -classpath $jar -d out\classes @srcs }
$classes = Get-ChildItem -Recurse out\classes -Filter *.class | ForEach-Object { $_.FullName }
Invoke-Step 'd8' { & "$bt\d8.bat" --min-api 29 --lib $jar --output out\dex @classes }

Copy-Item out\base.apk out\unsigned.apk
Add-Type -AssemblyName System.IO.Compression.FileSystem
$z = [System.IO.Compression.ZipFile]::Open("$p\out\unsigned.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, "$p\out\dex\classes.dex", 'classes.dex') | Out-Null
$z.Dispose()

Invoke-Step 'zipalign' { & "$bt\zipalign.exe" -f -p 4 out\unsigned.apk out\aligned.apk }
if (-not (Test-Path debug.keystore)) {
    Invoke-Step 'keytool' { & keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias key -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=hourlimit' }
}
Invoke-Step 'apksigner' { & "$bt\apksigner.bat" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out out\hourlimit.apk out\aligned.apk }
Invoke-Step 'verify' { & "$bt\apksigner.bat" verify out\hourlimit.apk }
Get-Item out\hourlimit.apk | Select-Object FullName, Length
