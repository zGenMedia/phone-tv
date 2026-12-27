# What is on the Start menu, with a picture for each: names, how to start them, and the program behind them.
param([string]$out)
$ErrorActionPreference = 'SilentlyContinue'
Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @"
using System; using System.Drawing; using System.Drawing.Imaging; using System.Runtime.InteropServices;
public static class ShellPicture {
  [ComImport, Guid("bcc18b79-ba16-442f-80c4-8a59c30c463b"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
  interface IFactory { [PreserveSig] int GetImage(SIZE size, int flags, out IntPtr bitmap); }
  [StructLayout(LayoutKind.Sequential)] struct SIZE { public int w, h; }
  [StructLayout(LayoutKind.Sequential)] struct DIB { public int type, w, h, stride; public short planes, bits; public IntPtr data; public int hs, hw, hh; public short hp, hb; public int c1, c2, c3, c4, c5, c6; public int m1, m2, m3; public IntPtr sec; public int off; }
  [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)] static extern void SHCreateItemFromParsingName(string path, IntPtr bind, [In] ref Guid id, [MarshalAs(UnmanagedType.Interface)] out IFactory item);
  [DllImport("gdi32.dll")] static extern int GetObject(IntPtr h, int size, out DIB d);
  [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr h);
  // An old program has only a small picture; Windows sets it in the middle of a large empty frame.
  static bool Mostly(Bitmap b) {
    for (int y = 12; y < b.Height - 12; y += 6) for (int x = 12; x < b.Width - 12; x += 6)
      if ((Math.Abs(x - b.Width / 2) > 40 || Math.Abs(y - b.Height / 2) > 40) && b.GetPixel(x, y).A > 12) return false;
    return b.Width > 100;
  }
  public static bool Save(string path, string file) { return Save(path, file, 256); }
  static bool Save(string path, string file, int size) {
    Guid id = typeof(IFactory).GUID; IFactory f; SHCreateItemFromParsingName(path, IntPtr.Zero, ref id, out f);
    SIZE s; s.w = size; s.h = size; IntPtr h;
    if (f.GetImage(s, 4, out h) != 0) return false;
    try {
      DIB d; GetObject(h, Marshal.SizeOf(typeof(DIB)), out d);
      if (d.bits != 32 || d.data == IntPtr.Zero) { using (Bitmap plain = Image.FromHbitmap(h)) plain.Save(file, ImageFormat.Png); return true; }
      using (Bitmap b = new Bitmap(d.w, Math.Abs(d.h), d.stride, PixelFormat.Format32bppPArgb, d.data)) using (Bitmap copy = new Bitmap(b)) {
        if (d.hh > 0) copy.RotateFlip(RotateFlipType.RotateNoneFlipY);
        if (size > 48 && Mostly(copy)) return Save(path, file, 48);
        copy.Save(file, ImageFormat.Png);
      }
      return true;
    } finally { DeleteObject(h); }
  }
}
"@
$links = @{}
$sh = New-Object -ComObject WScript.Shell
foreach ($dir in @("$env:ProgramData\Microsoft\Windows\Start Menu\Programs", "$env:APPDATA\Microsoft\Windows\Start Menu\Programs")) {
  Get-ChildItem $dir -Recurse -Filter *.lnk | ForEach-Object { $links[$_.BaseName] = $sh.CreateShortcut($_.FullName).TargetPath }
}
$md5 = [Security.Cryptography.MD5]::Create()
$found = @()
foreach ($a in Get-StartApps) {
  if ($a.AppID -match '^https?:' -or $a.Name -match '(?i)uninstall|read ?me|release notes|website|documentation|\bhelp\b|\bmanuals?\b' -or [string]$links[$a.Name] -match '(?i)\.(chm|txt|html?|pdf|url|md|rtf)$') { continue }
  $png = Join-Path $out (([BitConverter]::ToString($md5.ComputeHash([Text.Encoding]::UTF8.GetBytes($a.AppID))) -replace '-', '').Substring(0, 16) + '.png')
  if (-not (Test-Path $png)) { try { [void][ShellPicture]::Save("shell:AppsFolder\" + $a.AppID, $png) } catch { } }
  $found += [pscustomobject]@{ id = $a.AppID; name = $a.Name; target = [string]$links[$a.Name]; icon = $(if (Test-Path $png) { $png } else { '' }) }
}
[IO.File]::WriteAllText((Join-Path $out 'found.json'), (ConvertTo-Json @($found) -Compress), (New-Object Text.UTF8Encoding $false))
