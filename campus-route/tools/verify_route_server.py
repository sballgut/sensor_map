"""Run on team04. Uses deployed code/map, but ONLY a temporary DB and release directory."""
import json
from pathlib import Path
import sys
import tempfile
import uuid

sys.path.insert(0, '/opt/sensorae-server')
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
    ack = app.route('POST','/v1/candidates','Bearer isolated-app',body)
    assert ack == app.route('POST','/v1/candidates','Bearer isolated-app',body)
    for status in ['under_review','approved']:
        store.transition(ack['candidate_id'], {'status':status,'reason':'temporary contract test'})
    route = app.route('POST','/v1/admin/routes','Bearer isolated-admin',
                      dict(candidate_id=ack['candidate_id'],kind='graph',start_label='temporary test',map_version=graph['version'],node_ids=ids))
    catalog = app.route('GET','/v1/routes','Bearer isolated-app')
    detail = app.route('GET','/v1/routes/'+route['route_id'],'Bearer isolated-app')
    assert detail['node_ids'] == ids
    assert catalog['routes'][0]['route_id'] == detail['route_id']
    store.transition(ack['candidate_id'], {'status':'withdrawn','reason':'end temporary test'})
    assert route['route_id'] in app.route('GET','/v1/routes','Bearer isolated-app')['withdrawn_route_ids']
    try:
        app.route('GET','/v1/routes/'+route['route_id'],'Bearer isolated-app')
        raise AssertionError('withdrawn route was downloadable')
    except ApiError as error:
        assert error.status == 404
    print(json.dumps({'result':'passed','isolated':True,'detail':detail},ensure_ascii=False))
