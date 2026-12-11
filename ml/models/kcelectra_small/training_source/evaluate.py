"""Evaluate frozen Small checkpoints; never tune with these predictions."""
import csv
import json
import re
import numpy as np
import torch
from transformers import AutoTokenizer,AutoModelForSequenceClassification
from common import ROOT,OLD,URL,dump,encode,logits,metrics,probs,sha

def read(path):
    with path.open(encoding='utf-8-sig',newline='') as f:return list(csv.DictReader(f))

def bootstrap(rows,groups,old_scores,new_scores,old_t,new_t):
    y=np.array([int(r['label']) for r in rows]);keys=sorted(set(groups))
    members={g:np.flatnonzero(np.array(groups)==g) for g in keys}
    rng=np.random.default_rng(20260903);out=[]
    for _ in range(1000):
        ix=np.concatenate([members[g] for g in rng.choice(keys,len(keys),replace=True)])
        if len(set(y[ix]))<2:continue
        a=metrics(y[ix],np.array(old_scores)[ix],old_t);b=metrics(y[ix],np.array(new_scores)[ix],new_t)
        out.append([b[k]-a[k] for k in ('recall','f1','ap')])
    return {k:np.quantile(np.array(out)[:,j],[.025,.975]).tolist() for j,k in enumerate(('recall','f1','ap'))}

def main():
    torch.set_num_threads(6)
    selection_path=ROOT/'reports/locked_selection.json';locked_hash=sha(selection_path)
    selection=json.loads(selection_path.read_text(encoding='utf-8'))
    assert all((ROOT/f'models/{n}/model.safetensors').exists() for n in ('A8','B8'))
    p=OLD/'pipeline/ml/data/_build/eval.csv'
    protocol=json.loads((ROOT/'reports/protocol.json').read_text(encoding='utf-8'))
    assert sha(p)==protocol['eval_sha256']
    rows=read(p);y=[int(r['label']) for r in rows]
    assert len(rows)==326 and sum(y)==88
    old=json.loads((OLD/'reports/final_evaluation.json').read_text(encoding='utf-8'))
    assert old['eval_sha256']==sha(p)
    out={'eval_sha256':sha(p),'rows':326,'normal':238,'smishing':88,'selection_sha256':locked_hash,'models':{}}
    all_scores={}
    for name in ('A7','B7','A8','B8'):
        if name in ('A7','B7'):
            pred=read(OLD/f'reports/{name}_official_predictions.csv')
            assert [int(r['label']) for r in pred]==y
            assert [r['text_sha256'] for r in pred]==[__import__('hashlib').sha256(r['text'].encode()).hexdigest() for r in rows]
            assert sha(OLD/f'models/{name}/model.safetensors')==old['models'][name]['model_sha256']
            previous_scores=[float(r['score']) for r in pred];t=old['models'][name]['operating']['threshold']
            folder=OLD/'models'/name
            tok=AutoTokenizer.from_pretrained(folder,local_files_only=True)
            model=AutoModelForSequenceClassification.from_pretrained(folder,local_files_only=True).cuda()
            scores=probs(logits(model,[encode(tok,r['text']) for r in rows])).tolist()
            max_difference=float(np.max(np.abs(np.array(previous_scores)-scores)))
            assert max_difference<1e-4, 'Legacy inference no longer agrees with saved predictions.'
            out['models'][name]={'previous_model':True,'cv':old['models'][name]['cv'],'config':old['models'][name]['config'],
                'legacy_score_max_difference':max_difference,'previous_reported_operating':old['models'][name]['operating'],
                'model_sha256':sha(folder/'model.safetensors')}
            del model;torch.cuda.empty_cache()
        else:
            folder=ROOT/'models'/name
            tok=AutoTokenizer.from_pretrained(folder,local_files_only=True)
            model=AutoModelForSequenceClassification.from_pretrained(folder,local_files_only=True).cuda()
            seq=[encode(tok,r['text']) for r in rows]
            scores=probs(logits(model,seq)).tolist();t=selection[name]['operating_point']['threshold']
            repeat=probs(logits(model,seq[:8]))
            assert np.max(np.abs(np.array(scores[:8])-repeat))<1e-4
            out['models'][name]={'config':json.loads((folder/'training_config.json').read_text(encoding='utf-8')),
                'cv':{k:v for k,v in selection[name].items() if k not in ('scores','labels')},
                'model_sha256':sha(folder/'model.safetensors'),'size_mib':(folder/'model.safetensors').stat().st_size/2**20}
            del model;torch.cuda.empty_cache()
        sub={}
        for label,indices in {
            'no_url_by_same_regex':[i for i,r in enumerate(rows) if y[i] and not URL.search(r['text'])],
            'common_domain_text':[i for i,r in enumerate(rows) if y[i] and re.search(r't\.me|naver\.com|kakao\.com|band\.us',r['text'],re.I)]
        }.items():
            sub[label]={'caught':sum(scores[i]>=t for i in indices),'total':len(indices)}
        out['models'][name].update(operating=metrics(y,scores,t),fixed_05=metrics(y,scores,.5),subgroups=sub)
        all_scores[name]=scores
        dump(ROOT/f'reports/{name}_official_predictions.json',{'eval_sha256':sha(p),'scores':scores,'labels':y,'threshold':t})
    # Paired uncertainty: resample original template groups, not independent copies.
    master=read(OLD/'pipeline/ml/data/collected/dataset_20260824.csv')
    lookup={r['text']:r.get('dup_group') or r['id'] for r in master}
    groups=[lookup[r['text']] for r in rows]
    out['paired_delta_95ci']={}
    for a,b in [('A7','A8'),('B7','B8')]:
        out['paired_delta_95ci'][a+'_to_'+b]=bootstrap(rows,groups,all_scores[a],all_scores[b],
            out['models'][a]['operating']['threshold'],out['models'][b]['operating']['threshold'])
    out['inference_protocol']='All four saved checkpoints re-evaluated with FP32 logits and float64 softmax; same tokenizer/normalization/truncation contracts.'
    out['evaluation_code_sha256']=sha(__import__('pathlib').Path(__file__))
    out['limitations']=['Historical reused benchmark, not a fresh external test.',
        'No Android runtime/quantization or prospective real-world performance test.',
        'Friend checkpoint/code and eval hash unavailable; friend AP unreported.',
        'CV model selection and threshold fitting are optimistic; bootstrap only reflects this benchmark sample uncertainty.']
    immutable=json.loads((ROOT/'data/immutable_inputs.json').read_text(encoding='utf-8'))
    for path,h in immutable.items():assert sha(__import__('pathlib').Path(path))==h
    assert locked_hash==sha(selection_path)
    dump(ROOT/'reports/final_evaluation.json',out)
    for name,r in out['models'].items():print(json.dumps({'model':name,'operating':r['operating'],'fixed_05':r['fixed_05']}),flush=True)
    print(json.dumps(out['paired_delta_95ci']),flush=True)

if __name__=='__main__':main()
