# Run from a project-local sandbox prepared during S1, one foreground task per terminal.
param([Parameter(Mandatory)][ValidateSet('postgres','rustfs','verify','api','worker','web','smoke','mail','accounts')][string]$Task)
$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot/.."
if ($Task -eq 'mail') {
    & .\.local\mailpit\mailpit.exe --smtp 127.0.0.1:1025 --listen 127.0.0.1:8025
    exit $LASTEXITCODE
}
if ($Task -in 'web','smoke','accounts') {
    Set-Location web
    if ($Task -eq 'web') {npm.cmd run dev}
    elseif ($Task -eq 'accounts') {$env:EDGE='1'; node account-smoke.cjs}
    else {$env:EDGE='1'; node smoke.cjs}
    exit $LASTEXITCODE
}
if ($Task -eq 'postgres') {
    & .\.local\pg\bin\postgres.exe -D .local/pgdata -h 127.0.0.1 -p 55438
    exit $LASTEXITCODE
}
if ($Task -eq 'rustfs') {
    $env:RUSTFS_ACCESS_KEY='orbitroot'
    $env:RUSTFS_SECRET_KEY=Get-Content .local/root.pass
    $env:RUSTFS_ADDRESS='127.0.0.1:19580'
    $env:RUSTFS_CONSOLE_ADDRESS='127.0.0.1:19581'
    $env:RUSTFS_CONSOLE_ENABLE='false'
    & .\.local\rust\rustfs.exe .local/objects
    exit $LASTEXITCODE
}
if(Test-Path .local/jdk-home){ $env:JAVA_HOME=Get-Content .local/jdk-home }
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:DB_URL='jdbc:postgresql://127.0.0.1:55438/postgres'
$env:DB_USER='orbit'
$env:DB_PASSWORD=Get-Content .local/pg.pass
if ($Task -in 'verify','api') {
    $env:S3_ENDPOINT='http://127.0.0.1:19580'
    $env:S3_REGION='us-east-1'
    $env:S3_BUCKET='startrail-media'
    $env:S3_ACCESS_KEY='orbitapp'
    $env:S3_SECRET_KEY=Get-Content .local/s3.pass
}
if ($Task -eq 'verify') {
    $env:S1_STORAGE_TEST='true'
    Set-Location server
    .\mvnw.cmd -B -ntp verify
} else {
    $env:OPENAPI_ENABLED='true'
    $jar=".local/startrail-$Task.jar"
    Copy-Item server/target/startrail-0.1.0.jar $jar
    java -jar $jar "--spring.profiles.active=$Task"
}
exit $LASTEXITCODE

