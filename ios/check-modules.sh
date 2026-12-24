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
xcrun --sdk iphonesimulator --show-sdk-version
df -h "$PWD"
git diff --name-only | while IFS= read -r f; do
    if [[ "$f" == *.swift ]]; then xcrun swiftc -frontend -parse "$f"; fi
done
git submodule update --init --recursive --jobs 6
# Inert values for a simulator library target only. This does not produce an app.
python3 - <<'PY'
import json
cfg=json.load(open('build-system/template_minimal_development_configuration.json'))
cfg.update(api_id='0',api_hash='0'*32,bundle_id='org.ibek.telegraher',team_id='0000000000')
with open('.ghost-module.json','w') as fd: json.dump(cfg,fd)
PY
# An ios_framework applies the iOS target transition to its Swift dependencies.
# Building a bare swift_library here kept the macOS target and couldn't import UIKit.
python3 build-system/Make/Make.py build --buildNumber=1 --configuration=debug_sim_arm64 --configurationPath=.ghost-module.json --xcodeManagedCodesigning --target=//Telegram:TelegramUIFramework
