"""Offline KNN training. Read-only DB; never publishes releases."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
import math
from pathlib import Path
import random
import sqlite3
import statistics

R = 6371000.0
ORDER = [f'sensor {i:02d}' for i in range(1, 35)]

def xy(lat, lon, origin):
    return (R * math.cos(math.radians(origin['latitude'])) * math.radians(lon-origin['longitude']),
            R * math.radians(lat-origin['latitude']))

def latlon(x, y, origin):
    return (origin['latitude']+math.degrees(y/R),
            origin['longitude']+math.degrees(x/(R*math.cos(math.radians(origin['latitude'])))))

def inside(x, y, polygon):
    result = False
    for a, b in zip(polygon, polygon[1:]+polygon[:1]):
        if (a['y'] > y) != (b['y'] > y):
            if x < (b['x']-a['x'])*(y-a['y'])/(b['y']-a['y'])+a['x']:
                result = not result
    return result

def metres(a, b):
    p, q = math.radians(a[0]), math.radians(b[0])
    h = math.sin((q-p)/2)**2 + math.cos(p)*math.cos(q)*math.sin(math.radians(b[1]-a[1])/2)**2
    return 2*R*math.asin(math.sqrt(min(1, h)))

def predict(vector, model, origin):
    missing = model['missing_rssi']
    if all(v == missing for v in vector):
        return None
    neighbours = []
    for i, fp in enumerate(model['fingerprints']):
        delta = [(a-b)**2 for a,b in zip(vector, fp['rssi']) if a != missing or b != missing]
        distance = math.sqrt(sum(delta)/len(delta)) if delta else math.inf
        if distance <= model['max_distance_db']:
            neighbours.append((distance, i, fp))
    chosen = sorted(neighbours, key=lambda v: (v[0],v[1]))[:model['k']]
    if not chosen:
        return None
    weights = [1/(d+1) for d,_,_ in chosen]
    points = [xy(fp['lat'],fp['lon'],origin) for _,_,fp in chosen]
    pos = latlon(*(sum(p[j]*w for p,w in zip(points,weights))/sum(weights) for j in (0,1)), origin)
    radius = max(10, *(metres(pos,(fp['lat'],fp['lon'])) for _,_,fp in chosen))
    return {'lat':pos[0], 'lon':pos[1], 'radius_m':radius,
            'status':'uncertain' if sum(v!=missing for v in vector)==1 or radius>50 else 'valid'}

def split_sessions(rows, seed):
    sessions = sorted({r['session_id'] for r in rows})
    random.Random(seed).shuffle(sessions)
    if len(sessions)<2:
        return set(sessions), set()
    n = max(1, math.ceil(len(sessions)*0.2))
    return set(sessions[n:]), set(sessions[:n])

def label_ok(row, campus, legacy):
    provider = row.get('gps_provider')
    if provider != 'gps' and not (legacy and provider is None):
        return 'unverified_provider'
    vals = [row.get(k) for k in ('gps_lat','gps_lon','gps_accuracy','gps_age_ms')]
    if any(not isinstance(v,(int,float)) or not math.isfinite(v) for v in vals):
        return 'missing_label'
    lat, lon, acc, age = vals
    if not (0<=acc<=20 and 0<=age<=3000):
        return 'label_quality'
    if not inside(*xy(lat,lon,campus['origin']),campus['boundary']):
        return 'outside_campus'
    return None

def windows(rows, sessions, campus, legacy):
    buckets = defaultdict(list)
    # Only collection mode is admitted; guidance requires a separate consent contract.
    for r in rows:
        if r['session_id'] in sessions and r.get('sensor_id') in ORDER and isinstance(r.get('rssi'),(int,float)) and -104<=r['rssi']<=0:
            buckets[(r['session_id'],r['utc_ms']//10000)].append(r)
    output=[]
    rejected=Counter()
    for (session, slot), group in sorted(buckets.items()):
        end=(slot+1)*10000
        labels=[r for r in group if label_ok(r,campus,legacy) is None
                and abs(end-(r['utc_ms']-r['gps_age_ms']))<=2000]
        if not labels:
            rejected['no_label_within_2s_of_window_end']+=1
            continue
        label=min(labels,key=lambda r: abs(end-(r['utc_ms']-r['gps_age_ms'])))
        signal=defaultdict(list)
        for r in group:
            signal[r['sensor_id']].append(r['rssi'])
        output.append({'session_id':session,'slot':slot,'lat':label['gps_lat'],'lon':label['gps_lon'],
                       'rssi':[statistics.median(signal[s]) if signal[s] else -105 for s in ORDER]})
    return output,dict(rejected)

def run(args):
    if args.k < 1:
        raise ValueError('k must be positive')
    campus=json.loads(Path(args.map).read_text())
    if len(campus.get('boundary',[]))<3:
        raise ValueError('Campus polygon required')
    source=sqlite3.connect(Path(args.db).resolve().as_uri()+'?mode=ro',uri=True)
    db=sqlite3.connect(':memory:')
    source.backup(db)
    source.close()
    limit = getattr(args, 'packet_limit', None)
    if limit is None:
        query = db.execute('select payload from observations order by record_id')
    else:
        query = db.execute("select payload from observations where json_extract(payload,'$.mode')='collection' order by rowid limit ?", (limit,))
    raw = [json.loads(r[0]) for r in query]
    db.close()
    rows=[r for r in raw if r.get('mode')=='collection']
    train_sessions,test_sessions=split_sessions(rows,args.seed)
    train,train_drop=windows(rows,train_sessions,campus,args.allow_unverified_provider)
    test,test_drop=windows(rows,test_sessions,campus,args.allow_unverified_provider)
    model={'model_version':args.version,'type':'knn','k':args.k,'window_s':10,'missing_rssi':-105,
           'max_distance_db':12,'sensor_order':ORDER,
           'fingerprints':[{k:r[k] for k in ('lat','lon','rssi')} for r in train]}
    errors=[]
    states=Counter()
    for row in test:
        pred=predict(row['rssi'],model,campus['origin'])
        states[pred['status'] if pred else 'unknown']+=1
        if pred:
            errors.append(metres((pred['lat'],pred['lon']),(row['lat'],row['lon'])))
    report={'kind':'exploratory_unverified_provider' if args.allow_unverified_provider else 'strict',
            'deployable':False,'model_version':args.version,'seed':args.seed,'k':args.k,
            'observations_total':len(raw),'collection_observations':len(rows),
            'excluded_modes':dict(Counter(r.get('mode') for r in raw if r.get('mode')!='collection')),
            'provider_counts':dict(Counter(r.get('gps_provider','missing') for r in rows)),
            'label_filter_counts':dict(Counter(label_ok(r,campus,args.allow_unverified_provider) or 'eligible' for r in rows)),
            'train_sessions':sorted(train_sessions),'test_sessions':sorted(test_sessions),
            'train_fingerprints':len(train),'test_windows':len(test),'predicted_windows':len(errors),
            'test_states':dict(states),'median_error_m':statistics.median(errors) if errors else None,
            'prediction_rate_on_observed_windows':len(errors)/len(test) if test else None,
            'labelled_observed_test_window_seconds':10*len(test),
            'official_prediction_availability':None,'walking_duration_seconds':None,
            'train_window_rejections':train_drop,'test_window_rejections':test_drop,
            'limitations':['No release publication. GPS labels are references, not surveyed ground truth.',
                'Observation-derived windows omit silence and do not prove continuous scanning or walking time; NRF-11 is not satisfied.',
                'Missing GPS provider is accepted only in explicitly exploratory mode; it is never inferred as gps.',
                'Environmental payload parse failures do not exclude independently recorded RSSI of a recognised sensor.'],
            'input_sha256':hashlib.sha256(json.dumps(raw,sort_keys=True).encode()).hexdigest(),
            'map_sha256':hashlib.sha256(Path(args.map).read_bytes()).hexdigest()}
    out=Path(args.out)
    out.mkdir(parents=True,exist_ok=False)
    (out/'model.json').write_text(json.dumps(model,ensure_ascii=False,indent=2)+'\n')
    (out/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')
    print(json.dumps({k:report[k] for k in ('kind','observations_total','train_fingerprints','test_windows','predicted_windows','median_error_m','test_states')},ensure_ascii=False))

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--db',required=True)
    p.add_argument('--map',required=True)
    p.add_argument('--out',required=True)
    p.add_argument('--version',required=True)
    p.add_argument('--k',type=int,default=3)
    p.add_argument('--seed',type=int,default=42)
    p.add_argument('--allow-unverified-provider',action='store_true',help='Exploratory only; never an official accuracy evaluation')
    run(p.parse_args())
