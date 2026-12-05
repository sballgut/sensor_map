"""Run on team04. Uses deployed code/map, but ONLY a temporary DB and release directory."""
import json
from pathlib import Path
import sys
import tempfile
import uuid

sys.path.insert(0, '/tmp/campus-auto-publish')
from api import Store, Application, ApiError

source = Path('/var/lib/sensorae-server/releases/team-release-001')
graph = json.loads((source / 'graph.json').read_text())
destinations = json.loads((source / 'destinations.json').read_text())
nodes = {n['id']: n for n in graph['nodes']}
pair = None
for dest in destinations['destinations']:
    for edge in graph['edges']:
        if edge['to'] == dest['nodeId']:
            pair = dest, [edge['from'], edge['to']]
            break
    if pair:
        break
dest, ids = pair
with tempfile.TemporaryDirectory(prefix='campus-route-contract-') as temp:
    root = Path(temp)
    store = Store(root / 'test.db', root / 'releases')
    app = Application(store, 'isolated-app', 'isolated-admin')
    store.publish({'version':'contract-test', 'compatibility':1, 'source_dir':str(source), 'candidate_ids':[]})
    body = dict(client_submission_id=str(uuid.uuid4()), session_id=str(uuid.uuid4()), consent=True,
                consent_at_ms=1000000, title='ISOLATED CONTRACT TEST - NOT A WALK', description='Synthetic public map coordinates. Temporary DB only.',
                destination_id=dest['id'], map_version=graph['version'], evidence_record_ids=[],
                position_estimates=[dict(utc_ms=1001000+i*1000, latitude=nodes[n]['latitude'],longitude=nodes[n]['longitude'],
                                         uncertainty_m=5, status='valid', source='gps',segment=0) for i,n in enumerate(ids)])
    import copy
    def submit(value):
        value=copy.deepcopy(value)
        value['client_submission_id']=str(uuid.uuid4());value['session_id']=str(uuid.uuid4())
        cid=store.candidate(value)['candidate_id']
        store.transition(cid,dict(status='under_review',reason='isolated test'))
        return cid
    cid=submit(body)
    result=store.transition(cid,dict(status='approved',reason='isolated test'))
    rid=result['shared_route']['route_id']
    assert store.public_route(rid)['kind']=='polyline'
    assert store.publish_approved_gps(cid)['route_id']==rid
    assert len(store.route_list()['routes'])==1
    bad=copy.deepcopy(body);bad['position_estimates'][-1]['segment']=1
    cid2=submit(bad)
    before=len(store.detail(cid2)['reviews'])
    try:
        store.transition(cid2,dict(status='approved',reason='must fail'))
        raise AssertionError('split accepted')
    except ApiError as e: assert e.status==409
    assert store.detail(cid2)['status']=='under_review'
    assert len(store.detail(cid2)['reviews'])==before
    bad=copy.deepcopy(body)
    for p in bad['position_estimates']: p['latitude']=37.5
    cid3=submit(bad)
    try:
        store.transition(cid3,dict(status='approved',reason='must fail'))
        raise AssertionError('outside accepted')
    except ApiError as e: assert e.status==409
    assert store.detail(cid3)['status']=='under_review'
    store.transition(cid,dict(status='withdrawn',reason='isolated test'))
    assert rid in store.route_list()['withdrawn_route_ids']
    print('PASS: automatic publish, duplicate prevention, split/outside rollback, withdrawal; isolated DB only')
