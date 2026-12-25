"""Validate the signed artifact using Android SDK build-tools, not just the source manifest."""
import os, re, sys, subprocess, zipfile
from pathlib import Path
apk = Path(sys.argv[1]).resolve()
kind = sys.argv[2]
assert kind in ("release","debug")
build_tools_root = Path(os.environ['ANDROID_HOME']) / "build-tools"
tools = build_tools_root / os.environ.get("BUILD_TOOLS", "37.0.0")
if not tools.is_dir():
    candidates = sorted(p for p in build_tools_root.iterdir() if p.is_dir())
    assert candidates, f"No Android build-tools found in {build_tools_root}"
    tools = candidates[-1]
def run(tool,*args):
    return subprocess.check_output([str(tools/tool), *args], text=True)
signature = run('apksigner','verify','--verbose','--print-certs',apk)
assert 'Verified using v2 scheme (APK Signature Scheme v2): true' in signature
if kind == "release":
    assert "Android Debug" not in signature
    assert 'Verified using v3 scheme (APK Signature Scheme v3): true' in signature
run('zipalign','-c','-P','16','4',apk)
manifest = run('aapt2','dump','xmltree',apk,'--file','AndroidManifest.xml')
badging = run('aapt2','dump','badging',apk)
package = 'io.gecklip.browser' + ('.test' if kind == 'debug' else '')
assert "package: name='"+package+"'" in badging
assert 'application-debuggable' not in badging
for flag in ('allowBackup','usesCleartextTraffic','fullBackupContent'):
    assert re.search(r':'+flag+r'\([^)]+\)=false',manifest), flag
for flag in ('networkSecurityConfig','dataExtractionRules'):
    assert re.search(r':'+flag+r'\([^)]+\)=@',manifest), flag
assert not re.search(r':(debuggable|testOnly|profileableByShell)\([^)]+\)=true',manifest)
assert len(re.findall(r':exported\([^)]+\)=true',manifest)) == 2
assert 'android.permission.DUMP' in manifest and 'ProfileInstallReceiver' in manifest
perms = set(re.findall("uses-permission: name='([^']+)'",badging))
allowed = {'android.permission.'+name for name in ('INTERNET','HIDE_OVERLAY_WINDOWS','ACCESS_NETWORK_STATE',
    'MODIFY_AUDIO_SETTINGS','WAKE_LOCK','READ_EXTERNAL_STORAGE','WRITE_EXTERNAL_STORAGE')}
allowed.add(package + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION')
assert not (perms - allowed), perms - allowed
for line in badging.splitlines():
    if 'EXTERNAL_STORAGE' in line and line.startswith("uses-permission:"):
        assert "maxSdkVersion='28'" in line
with zipfile.ZipFile(apk) as z:
    assert z.testzip() is None
    assert not any(p.endswith(('.p12','.jks','.keystore','.pem','.key')) for p in z.namelist())
print(package, 'signed APK checks passed')
print(signature)
