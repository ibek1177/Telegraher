#!/bin/bash
set -euo pipefail
kit="$(cd "$(dirname "$0")" && pwd)"
root="$(pwd)"
revision="$(cat "$kit/revision.txt")"
test "$(uname -s)" = Darwin || { echo 'macOS and Xcode are required'; exit 1; }
if [[ -e "$root/Telegram-iOS" ]]; then echo "Use a new working directory"; exit 1; fi
git init -q Telegram-iOS
cd Telegram-iOS
git remote add origin https://github.com/TelegramMessenger/Telegram-iOS.git
git fetch --depth=1 origin "$revision"
git checkout -q --detach FETCH_HEAD
python3 "$kit/apply.py" "$PWD"
xcodebuild -version
git diff --name-only | while IFS= read -r f; do
    if [[ "$f" == *.swift ]]; then xcrun swiftc -frontend -parse "$f"; fi
done
echo 'Swift syntax passed'
python3 - <<'PY'
import json,subprocess,pathlib
p=pathlib.Path
required=json.load(open('versions.json'))['xcode']
candidates=['']+[str(x/'Contents/Developer') for x in p('/Applications').glob('Xcode*.app')]
import os
for d in candidates:
    env=dict(os.environ)
    if d: env['DEVELOPER_DIR']=d
    proc=subprocess.run(['xcodebuild','-version'],env=env,text=True,capture_output=True)
    if proc.returncode==0 and proc.stdout.splitlines()[0]=='Xcode '+required:
        p('.ghost-xcode').write_text(env.get('DEVELOPER_DIR',''))
        break
else: raise SystemExit('Required Xcode '+required+' is unavailable on this runner')
PY
dev="$(cat .ghost-xcode)"
if [[ -n "$dev" ]]; then export DEVELOPER_DIR="$dev"; fi
xcodebuild -version
git diff --name-only | while IFS= read -r f; do
    if [[ "$f" == *.swift ]]; then xcrun swiftc -frontend -parse "$f"; fi
done
if [[ "${VERIFY_ONLY:-1}" = 1 ]]; then echo "Swift syntax checked"; exit 0; fi
if [[ -z "${TG_API_ID:-}" || -z "${TG_API_HASH:-}" ]]; then
    echo "::error::This build needs Telegram API credentials in a private build environment."
    exit 1
fi
git submodule update --init --recursive --jobs 6
umask 077
tmp="$(mktemp -d)"
trap 'rm -f "$tmp/config.json"; rmdir "$tmp" || true' EXIT
python3 "$kit/config.py" "$tmp/config.json"
unset TG_API_ID TG_API_HASH
python3 build-system/Make/Make.py --cacheDir="$HOME/telegraher-cache" build \
    --configurationPath="$tmp/config.json" --xcodeManagedCodesigning \
    --buildNumber="${GITHUB_RUN_NUMBER:-1}" --configuration=release_arm64 \
    --outputBuildArtifactsPath="$root/out"
python3 - "$root/out/Telegram.ipa" <<'PY'
import sys,zipfile,plistlib,re
with zipfile.ZipFile(sys.argv[1]) as z:
    app,=[s for s in z.namelist() if re.fullmatch(r'Payload/[^/]+\.app/Info.plist',s)]
    info=plistlib.loads(z.read(app))
    assert info['CFBundleDisplayName']=='Telegraher'
    assert 'iPhoneOS' in info['CFBundleSupportedPlatforms']
    assert all('.appex/' not in s for s in z.namelist())
    assert z.testzip() is None
PY
mv "$root/out/Telegram.ipa" "$root/out/Telegraher-unsigned.ipa"
