import json, subprocess, sys
from pathlib import Path
here = Path(__file__).resolve().parent
revision = (here/'revision.txt').read_text().strip()

def transform(root, dry=False):
    files = {}
    dock = (here/'GhostDock.swift').read_text(encoding='utf-8')
    for rel, edits in json.loads((here/'changes.json').read_text(encoding='utf-8')).items():
        target = (root/rel).resolve()
        if root not in target.parents:
            raise ValueError(rel)
        src = target.read_text(encoding='utf-8')
        for old, new, count in edits:
            if src.count(old) != count:
                raise ValueError('Unexpected source or patch already applied: ' + rel + ' ' + old[:70])
            src = src.replace(old, new)
        if target.name in ('ChatListController.swift','ChatListV2Screen.swift'):
            src += '\n' + dock
        files[target] = src
    if not dry:
        for target, src in files.items():
            target.write_bytes(src.encode('utf-8'))
    return files

if __name__ == '__main__':
    root = Path(sys.argv[1]).resolve()
    if subprocess.check_output(['git','rev-parse','HEAD'],cwd=root,text=True).strip() != revision:
        sys.exit('Wrong Telegram-iOS revision')
    if subprocess.check_output(['git','status','--porcelain','--untracked-files=no'],cwd=root,text=True).strip():
        sys.exit('Use a clean checkout')
    print('Verified files:',len(transform(root, '--check' in sys.argv)))
