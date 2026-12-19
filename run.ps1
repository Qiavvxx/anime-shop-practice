$ErrorActionPreference = "Stop"
$ProjectDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ProjectDir

$JdbcVersion = "3.55.0.0"
$JdbcJar = ".deps/sqlite-jdbc-$JdbcVersion.jar"
if (Test-Path "build/classes") {
    Remove-Item -Recurse -Force "build/classes"
}
New-Item -ItemType Directory -Force -Path ".deps", "build/classes" | Out-Null

if (-not (Test-Path $JdbcJar) -or (Get-Item $JdbcJar).Length -eq 0) {
    Write-Host "Загружается драйвер SQLite JDBC $JdbcVersion..."
    Invoke-WebRequest -Uri "https://repo.maven.apache.org/maven2/org/xerial/sqlite-jdbc/$JdbcVersion/sqlite-jdbc-$JdbcVersion.jar" -OutFile "$JdbcJar.tmp"
    Move-Item -Force "$JdbcJar.tmp" $JdbcJar
}

$MainSources = Get-ChildItem -Path "src/main/java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 17 -cp $JdbcJar -d "build/classes" $MainSources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (Test-Path "src/main/resources") {
    Copy-Item -Recurse -Force "src/main/resources/*" "build/classes/"
}

$Classpath = "build/classes;$JdbcJar"
if ($args.Count -gt 0 -and $args[0] -eq "--test") {
    $TestSources = Get-ChildItem -Path "src/test/java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
    & javac -encoding UTF-8 --release 17 -cp $Classpath -d "build/classes" $TestSources
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    if (Test-Path "src/test/resources") {
        Copy-Item -Recurse -Force "src/test/resources/*" "build/classes/"
    }
    & java --enable-native-access=ALL-UNNAMED -ea -cp $Classpath ru.mirea.animeshop.data.ShopDatabaseTest
} else {
    & java --enable-native-access=ALL-UNNAMED -cp $Classpath ru.mirea.animeshop.Main @args
}
exit $LASTEXITCODE
