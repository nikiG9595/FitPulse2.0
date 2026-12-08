param(
    # Folder with gym photos named by slug: adeo-performance-ruse.jpg or adeo-performance-ruse-02.webp (jpg/jpeg/png/webp).
    [string]$Source = (Join-Path $PSScriptRoot '..\new-images'),
    # Where the gym photos are served from (/images/gyms/...).
    [string]$Target = (Join-Path $PSScriptRoot '..\src\main\resources\static\images\gyms'),
    # Longest side in pixels; the existing gym photos are about 1024-1120 px wide.
    [int]$MaxSide = 1120,
    [double]$Quality = 0.8
)
# Compresses gym photos to WebP, keeping the aspect ratio. A file without a -NN number becomes -01 (the cover).
# No image tools are needed: headless Chrome or Edge encodes the WebP. Linking the photos to the gyms is a Flyway migration.
$ErrorActionPreference = 'Stop'
$browser = @(
    "$env:ProgramFiles\Google\Chrome\Application\chrome.exe",
    "${env:ProgramFiles(x86)}\Google\Chrome\Application\chrome.exe",
    "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $browser) { throw 'Chrome or Edge is required.' }
$files = Get-ChildItem -Path $Source -File | Where-Object { $_.Extension -match '^\.(jpe?g|png|webp)$' }
if (-not $files) { throw "No photos in $Source" }
$mime = @{ '.jpg' = 'image/jpeg'; '.jpeg' = 'image/jpeg'; '.png' = 'image/png'; '.webp' = 'image/webp' }
$work = Join-Path ([IO.Path]::GetTempPath()) ('fitpulse-gym-webp-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $work | Out-Null
try {
    foreach ($file in $files) {
        $name = $file.BaseName.ToLowerInvariant()
        if ($name -notmatch '-\d{2}$') { $name += '-01' }
        $type = $mime[$file.Extension.ToLowerInvariant()]
        $data = [Convert]::ToBase64String([IO.File]::ReadAllBytes($file.FullName))
        $page = Join-Path $work 'convert.html'
        @"
<!doctype html><html><body><script>
const image = new Image();
image.onload = () => {
  const scale = Math.min(1, $MaxSide / Math.max(image.width, image.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(image.width * scale);
  canvas.height = Math.round(image.height * scale);
  const context = canvas.getContext('2d');
  context.imageSmoothingQuality = 'high';
  context.drawImage(image, 0, 0, canvas.width, canvas.height);
  const out = document.createElement('pre');
  out.id = 'webp';
  out.textContent = canvas.width + 'x' + canvas.height + ' ' + canvas.toDataURL('image/webp', $Quality);
  document.body.append(out);
};
image.src = 'data:$type;base64,$data';
</script></body></html>
"@ | Set-Content -Path $page -Encoding UTF8
        $uri = ([Uri]$page).AbsoluteUri
        $dom = & $browser --headless=new --disable-gpu "--user-data-dir=$work\profile" --virtual-time-budget=5000 --dump-dom $uri 2>$null | Out-String
        $match = [regex]::Match($dom, '(\d+x\d+) data:image/webp;base64,([A-Za-z0-9+/=]+)')
        if (-not $match.Success) { throw "Could not convert $($file.Name)" }
        $output = Join-Path $Target ($name + '.webp')
        [IO.File]::WriteAllBytes($output, [Convert]::FromBase64String($match.Groups[2].Value))
        Write-Output ("{0} -> {1}.webp {2} ({3:N0} -> {4:N0} bytes)" -f $file.Name, $name, $match.Groups[1].Value, $file.Length, (Get-Item $output).Length)
    }
} finally {
    Remove-Item -Recurse -Force -Path $work -ErrorAction SilentlyContinue
}
