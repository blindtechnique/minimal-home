# Сборка Minimal Home без Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
$ErrorActionPreference = 'Stop'
$here  = $PSScriptRoot
$bt = "$env:ANDROID_HOME\build-tools\34.0.0"
$jar = "$env:ANDROID_HOME\platforms\android-34\android.jar"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$out = Join-Path $here 'build'
$out = Join-Path $out ([guid]::NewGuid().ToString())
try {
New-Item -ItemType Directory -Force "$out\classes", "$out\gen", "$out\dex" | Out-Null

function Check($what) { if ($LASTEXITCODE -ne 0) { throw "$what failed ($LASTEXITCODE)" } }

# Иконка и баннер рисуются при сборке, чтобы не хранить бинарники.
Add-Type -AssemblyName System.Drawing
function Draw([string]$path, [int]$w, [int]$h) {
    $bmp = New-Object System.Drawing.Bitmap $w, $h
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = 'AntiAlias'; $g.TextRenderingHint = 'AntiAliasGridFit'
    $rect = New-Object System.Drawing.Rectangle 0, 0, $w, $h
    $br = New-Object System.Drawing.Drawing2D.LinearGradientBrush $rect, ([System.Drawing.Color]::FromArgb(255, 32, 58, 67)), ([System.Drawing.Color]::FromArgb(255, 44, 83, 100)), 45
    $g.FillRectangle($br, $rect)
    $hill = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(150, 255, 255, 255))
    $g.FillEllipse($hill, [int](-$w * 0.2), [int]($h * 0.62), [int]($w * 0.9), [int]($h * 0.9))
    $g.FillEllipse((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(90, 255, 255, 255))), [int]($w * 0.35), [int]($h * 0.7), [int]($w), [int]($h * 0.9))
    $g.FillEllipse((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(230, 255, 220, 150))), [int]($w * 0.62), [int]($h * 0.16), [int]($h * 0.26), [int]($h * 0.26))
    if ($w -gt $h) {
        $f = New-Object System.Drawing.Font 'Segoe UI Light', ([float]($h * 0.2)), ([System.Drawing.FontStyle]::Regular), ([System.Drawing.GraphicsUnit]::Pixel)
        $g.DrawString('Minimal Home', $f, [System.Drawing.Brushes]::White, [float]($w * 0.07), [float]($h * 0.12))
    }
    $g.Dispose(); $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose()
}
New-Item -ItemType Directory -Force "$out\res\drawable" | Out-Null
Copy-Item "$here\res\xml" "$out\res" -Recurse
Draw "$out\res\drawable\icon.png" 192 192
Draw "$out\res\drawable\banner.png" 320 180

& "$bt\aapt2.exe" compile --dir "$out\res" -o "$out\res.zip"; Check 'aapt2 compile'
& "$bt\aapt2.exe" link -A "$here\assets" -o "$out\base.apk" -I $jar --manifest "$here\AndroidManifest.xml" `
    --min-sdk-version 28 --target-sdk-version 34 --java "$out\gen" "$out\res.zip"; Check 'aapt2 link'

$sources = @(Get-ChildItem -Recurse "$here\src", "$out\gen" -Filter *.java | ForEach-Object FullName)
& javac -encoding UTF-8 --release 8 -classpath $jar -d "$out\classes" @sources 2>&1 | Where-Object { $_ -notmatch '^Note:' }; Check 'javac'

$classes = @(Get-ChildItem -Recurse "$out\classes" -Filter *.class | ForEach-Object FullName)
& "$bt\d8.bat" --release --min-api 28 --lib $jar --output "$out\dex" @classes; Check 'd8'

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$out\base.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", 'classes.dex') | Out-Null
$zip.Dispose()

& "$bt\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk"; Check 'zipalign'

if (!$env:MH_KEYSTORE) { throw 'Set MH_KEYSTORE to your own signing keystore path' }
& "$bt\apksigner.bat" sign --ks $env:MH_KEYSTORE --ks-pass env:MH_PASSWORD --out "$out\verified.apk" "$out\aligned.apk"; Check 'sign'
& "$bt\apksigner.bat" verify --print-certs "$out\verified.apk"; Check 'verify'


$destination=Join-Path $here 'MinimalHome.apk'
if(Test-Path -LiteralPath $destination){
    [IO.File]::Replace("$out\verified.apk",$destination,"$out\previous.apk")
}else{
    [IO.File]::Move("$out\verified.apk",$destination)
}
} finally {
    $base=[IO.Path]::GetFullPath((Join-Path $here 'build'))
    $dir=[IO.Path]::GetFullPath($out)
    if([IO.Path]::GetDirectoryName($dir) -eq $base -and [IO.Path]::GetFileName($dir) -match '^[0-9a-f-]{36}$' -and (Test-Path -LiteralPath $dir)){
        Remove-Item -LiteralPath $dir -Recurse -Force
    }
}
