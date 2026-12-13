$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    py -3 -m pip install -r requirements.txt
    if ($LASTEXITCODE) { throw 'Abhängigkeiten konnten nicht installiert werden.' }
    py -3 -m PyInstaller --noconfirm --clean --windowed --onedir --name Aether-Studio --distpath dist --workpath .build --add-data "web;web" --add-data "hardware;hardware" --add-data "builtin-catalog.json;." --hidden-import skill_validation --paths . studio.py
    if ($LASTEXITCODE) { throw 'Aether Studio konnte nicht gebaut werden.' }
    Write-Output (Join-Path $PSScriptRoot 'dist\Aether-Studio\Aether-Studio.exe')
}
finally {
    Pop-Location
}
