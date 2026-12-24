import json, os, re, sys
from pathlib import Path
cfg=json.loads(Path('build-system/template_minimal_development_configuration.json').read_text())
appid=os.environ.get('TG_API_ID','')
api_hash=os.environ.get('TG_API_HASH','')
if not re.fullmatch('[1-9][0-9]{0,9}',appid) or int(appid)>2147483647 or not re.fullmatch('[a-fA-F0-9]{32}',api_hash):
    sys.exit('Set valid TG_API_ID and TG_API_HASH secrets in a private repository.')
cfg.update(api_id=appid,api_hash=api_hash,bundle_id='org.ibek.telegraher',team_id='0000000000',
           app_specific_url_scheme='telegraher',is_internal_build='false')
Path(sys.argv[1]).write_text(json.dumps(cfg))
