$ErrorActionPreference = "Stop"
$ProjectDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ProjectDir

$JdbcVersion = "3.55.0.0"
$JdbcJar = ".deps/sqlite-jdbc-$JdbcVersion.jar"
New-Item -ItemType Directory -Force -Path ".deps", "build/classes" | Out-Null

if (-not (Test-Path $JdbcJar) -or (Get-Item $JdbcJar).Length -eq 0) {
    Write-Host "Загружается драйвер SQLite JDBC $JdbcVersion..."
    Invoke-WebRequest -Uri "https://repo.maven.apache.org/maven2/org/xerial/sqlite-jdbc/$JdbcVersion/sqlite-jdbc-$JdbcVersion.jar" -OutFile "$JdbcJar.tmp"
    Move-Item -Force "$JdbcJar.tmp" $JdbcJar
}

$MainSources = Get-ChildItem -Path "src/main/java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& javac --release 17 -cp $JdbcJar -d "build/classes" $MainSources
if (Test-Path "src/main/resources") {
    Copy-Item -Recurse -Force "src/main/resources/*" "build/classes/"
}

$Classpath = "build/classes;$JdbcJar"
if ($args.Count -gt 0 -and $args[0] -eq "--test") {
    $TestSources = Get-ChildItem -Path "src/test/java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
    & javac --release 17 -cp $Classpath -d "build/classes" $TestSources
    & java -ea -cp $Classpath ru.mirea.animeshop.data.ShopDatabaseTest
} else {
    & java -cp $Classpath ru.mirea.animeshop.Main @args
}
