param(
    # Folder with the source PNG files, e.g. run-walk-start.png and run-walk-finish.png.
    [string]$Source = (Join-Path $PSScriptRoot '..\new-images'),
    # Where the WebP files go; ExerciseImages finds <code>-start/-finish/-hold.webp here automatically.
    [string]$Target = (Join-Path $PSScriptRoot '..\src\main\resources\static\images\exercises'),
    [int]$Size = 420,
    [double]$Quality = 0.9
)
# Converts PNG exercise frames to square WebP like the existing library images (fit inside the
# square, transparent padding). No image tools are needed: headless Chrome or Edge encodes the WebP.
$ErrorActionPreference = 'Stop'
$browser = @(
    "$env:ProgramFiles\Google\Chrome\Application\chrome.exe",
    "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $browser) { throw 'Chrome or Edge is required.' }
$files = Get-ChildItem -Path $Source -Filter *.png
if (-not $files) { throw "No PNG files in $Source" }
$work = Join-Path ([IO.Path]::GetTempPath()) ('fitpulse-webp-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $work | Out-Null
try {
    foreach ($file in $files) {
        $data = [Convert]::ToBase64String([IO.File]::ReadAllBytes($file.FullName))
        $page = Join-Path $work 'convert.html'
        @"
<!doctype html><html><body><script>
const image = new Image();
image.onload = () => {
  const size = $Size, canvas = document.createElement('canvas');
  canvas.width = canvas.height = size;
  const scale = Math.min(size / image.width, size / image.height);
  const width = image.width * scale, height = image.height * scale;
  canvas.getContext('2d').drawImage(image, (size - width) / 2, (size - height) / 2, width, height);
  const out = document.createElement('pre');
  out.id = 'webp';
  out.textContent = canvas.toDataURL('image/webp', $Quality);
  document.body.append(out);
};
image.src = 'data:image/png;base64,$data';
</script></body></html>
"@ | Set-Content -Path $page -Encoding UTF8
        $uri = ([Uri]$page).AbsoluteUri
        $dom = & $browser --headless=new --disable-gpu "--user-data-dir=$work\profile" --virtual-time-budget=5000 --dump-dom $uri 2>$null | Out-String
        $match = [regex]::Match($dom, 'data:image/webp;base64,([A-Za-z0-9+/=]+)')
        if (-not $match.Success) { throw "Could not convert $($file.Name)" }
        $output = Join-Path $Target ($file.BaseName + '.webp')
        [IO.File]::WriteAllBytes($output, [Convert]::FromBase64String($match.Groups[1].Value))
        Write-Output ("{0} -> {1} ({2:N0} bytes)" -f $file.Name, $output, (Get-Item $output).Length)
    }
} finally {
    Remove-Item -Recurse -Force -Path $work -ErrorAction SilentlyContinue
}
