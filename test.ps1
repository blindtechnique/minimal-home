$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$env:JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
$files=Get-ChildItem src/tv/minimal/home/*.java, tests/*.java | Where-Object BaseName -In @(
    'Forecast','ClockMotion','Rules','StudioOptions','TclRemote','Release','StudioServer','StudioAuth',
    'ForecastTest','RulesTest','ReleaseTest','ServerTest','SessionTest','Loopback'
)
& javac -encoding UTF-8 -cp json.jar -d build/tests @($files.FullName)
if($LASTEXITCODE){throw 'Test compilation failed'}
foreach($test in 'ForecastTest','RulesTest','ReleaseTest','ServerTest','SessionTest'){
    & java -ea -cp "build/tests;json.jar" "tv.minimal.home.$test"
    if($LASTEXITCODE){throw $test}
}
foreach($test in 'browser','online'){
    & node "tests/$test.cjs"
    if($LASTEXITCODE){throw $test}
}
