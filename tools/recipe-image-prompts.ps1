# Lists recipes that still use the placeholder image and writes OpenAI image prompts for them.
# Usage: powershell -File tools\recipe-image-prompts.ps1   (from the project root)
# Output: docs\recipe-images-to-generate.csv (UTF-8 with BOM, opens correctly in Excel)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$resources = Join-Path $root 'src\main\resources'

function Read-Properties([string]$path) {
    $map = @{}
    foreach ($line in [IO.File]::ReadAllLines($path, [Text.Encoding]::UTF8)) {
        if ($line -match '^\s*[#!]' -or $line -notmatch '=') { continue }
        $i = $line.IndexOf('=')
        $value = [regex]::Unescape($line.Substring($i + 1).Trim()) -replace '\\(.)', '$1'
        $map[$line.Substring(0, $i).Trim()] = $value
    }
    $map
}

# Bulgarian catalog text -> English, the same way UiText.catalog() translates the English site.
$bg = Read-Properties (Join-Path $resources 'messages_bg.properties')
$en = Read-Properties (Join-Path $resources 'messages_en.properties')
$toEnglish = @{}
foreach ($key in $bg.Keys) {
    if ($key.StartsWith('catalog.') -and $en.ContainsKey($key)) { $toEnglish[$bg[$key]] = $en[$key] }
}
function English([string]$text) { if ($toEnglish.ContainsKey($text)) { $toEnglish[$text] } else { $text } }
# Meal labels live outside the catalog keys.
$toEnglish["Междинно хранене"] = "Snack"
$toEnglish["Следобедно хранене"] = "Afternoon snack"

$recipes = Get-Content -Raw -Encoding UTF8 (Join-Path $resources 'content\recipes.json') | ConvertFrom-Json

# Recipes that appear in the six main plans come first: they are shown on the plan pages too.
$inMenus = @{}
foreach ($file in Get-ChildItem (Join-Path $resources 'content\menus\*.json')) {
    $text = [IO.File]::ReadAllText($file.FullName, [Text.Encoding]::UTF8)
    foreach ($m in [regex]::Matches($text, '"recipeCode"\s*:\s*"(recipe-\d{3})"')) { $inMenus[$m.Groups[1].Value] = $true }
    foreach ($m in [regex]::Matches($text, '"name"\s*:\s*"([^"]+)"')) { $inMenus[$m.Groups[1].Value] = $true }
}

$style = 'Realistic professional food photograph, single serving, shot from a 35-45 degree angle, close-up so the dish fills most of the frame, ' +
         'served on a matte neutral stoneware plate or bowl (whichever suits the dish), soft natural daylight from the side, warm natural colours, ' +
         'shallow depth of field with a softly blurred background, rustic dark stone or light linen surface, a folded linen napkin at the edge. ' +
         'Only the listed foods, realistic home-cooked portion. No people, no hands, no text, no labels, no logos, no packaging. Landscape 3:2, 1536x1024.'

$rows = foreach ($r in $recipes) {
    $path = $r.imagePath
    $valid = $path -and $path -match '^/images/meals/recipes/[a-zA-Z0-9-]+\.(jpg|png)$' -and (Test-Path (Join-Path $resources ('static' + $path)))
    if ($valid) { continue }
    $planned = $inMenus.ContainsKey($r.code) -or $inMenus.ContainsKey($r.name)
    # Oil, salt and spices (under 8 g) are left out: they are not visible and only confuse the image model.
    # Weighing states such as "raw" are left out too, otherwise the model draws uncooked food.
    $foods = $r.meal.ingredients | Where-Object { $_.grams -ge 8 } | ForEach-Object {
        '{0} g {1}' -f [math]::Round($_.grams), (English $_.name)
    }
    $nameEn = English $r.name
    [pscustomobject]@{
        priority  = if ($planned) { 'plan' } else { 'replacement' }
        file      = 'gen-' + $r.code + '.png'
        code      = $r.code
        name_bg   = $r.name
        name_en   = $nameEn
        meal_type = English $r.label
        prompt    = "$nameEn ($(English $r.label)). Visible foods: $($foods -join ', '). $style"
    }
}
$rows = @($rows | Sort-Object @{ Expression = { $_.priority -ne 'plan' } }, code)
$out = Join-Path $root 'docs\recipe-images-to-generate.csv'
$rows | Export-Csv -Path $out -NoTypeInformation -Encoding UTF8
"Written $($rows.Count) recipes ($(@($rows | Where-Object priority -eq 'plan').Count) used in plans) to $out"
$untranslated = @($rows | Where-Object { $_.name_en -eq $_.name_bg }).Count
"Recipe names without an English translation: $untranslated"
