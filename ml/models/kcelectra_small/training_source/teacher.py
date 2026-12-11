import gc
import json
import math
import time
import numpy as np
import torch
from transformers import AutoTokenizer,AutoModelForSequenceClassification,get_linear_schedule_with_warmup
from common import ROOT,TEACHER,batch_ids,dump,encode,get_data,logits,metrics,probs,seed_all,views,sha

def train_teacher(rows,valid,tag):
    folder=ROOT/'teachers'/tag
    score_path=folder/'targets.npz'
    if score_path.exists():
        z=np.load(score_path)
        assert z['uids'].tolist()==[r['uid'] for r in rows]
        return score_path
    seed_all();torch.cuda.reset_peak_memory_stats()
    tok=AutoTokenizer.from_pretrained(TEACHER,local_files_only=True)
    seq=[[encode(tok,v) for v in views(r['text'])] for r in rows]
    val_seq=[encode(tok,r['text']) for r in valid]
    model=AutoModelForSequenceClassification.from_pretrained(TEACHER,num_labels=2,local_files_only=True,
        id2label={0:'normal',1:'smishing'},label2id={'normal':0,'smishing':1}).cuda()
    optimizer=torch.optim.AdamW([
        {'params':[p for n,p in model.named_parameters() if not ('bias' in n or 'LayerNorm.weight' in n)],'weight_decay':.01},
        {'params':[p for n,p in model.named_parameters() if 'bias' in n or 'LayerNorm.weight' in n],'weight_decay':0.}
    ],lr=2e-5)
    batch=16;accum=2;steps=math.ceil(math.ceil(len(rows)/batch)/accum)
    schedule=get_linear_schedule_with_warmup(optimizer,math.ceil(steps*4*.1),steps*4)
    y=np.array([int(r['label']) for r in rows]);counts=np.bincount(y,minlength=2)
    weights=torch.tensor(len(rows)/(2*counts),dtype=torch.float32,device='cuda')
    history=[]
    for epoch in range(1,5):
        start=time.monotonic();model.train();order=np.random.permutation(len(rows));loss_total=0.;seen=0
        optimizer.zero_grad(set_to_none=True)
        n_micro=math.ceil(len(rows)/batch)
        for j in range(n_micro):
            ix=order[j*batch:(j+1)*batch]
            yy=torch.tensor(y[ix],device='cuda')
            with torch.autocast('cuda',dtype=torch.bfloat16):
                zz=model(**batch_ids([seq[i][0] for i in ix])).logits.float()
                ce=torch.nn.functional.cross_entropy(zz,yy,weight=weights)
            assert torch.isfinite(ce)
            denom=min(accum,n_micro-(j//accum)*accum)
            (ce/denom).backward()
            if (j+1)%accum==0 or j==n_micro-1:
                torch.nn.utils.clip_grad_norm_(model.parameters(),1.,error_if_nonfinite=True)
                optimizer.step();schedule.step();optimizer.zero_grad(set_to_none=True)
            loss_total+=ce.item()*len(ix);seen+=len(ix)
        entry={'epoch':epoch,'train_loss':loss_total/seen,'seconds':time.monotonic()-start}
        if valid:
            scores=probs(logits(model,val_seq,batch=16)).tolist()
            entry.update(scores=scores,validation=metrics([int(r['label']) for r in valid],scores))
        history.append(entry);dump(folder/'history.json',history)
        print(json.dumps({'teacher':tag,**{k:v for k,v in entry.items() if k!='scores'}}),flush=True)
    # Fixed epoch4 teacher, not selected using a validation/test label.
    raw=logits(model,[s[0] for s in seq],batch=16)
    removed=logits(model,[s[1] for s in seq],batch=16)
    folder.mkdir(parents=True,exist_ok=True)
    np.savez_compressed(score_path,uids=np.array([r['uid'] for r in rows]),raw=raw,removed=removed)
    metadata={'base':TEACHER,'commit':model.config._commit_hash,'parameters':sum(p.numel() for p in model.parameters()),
              'epochs':4,'lr':2e-5,'batch':batch,'gradient_accumulation':accum,'steps':steps*4,
              'labels':counts.tolist(),'max_allocated_gib':torch.cuda.max_memory_allocated()/2**30,
              'target_sha256':sha(score_path),'no_official_eval_used':True}
    if not valid:
        model.save_pretrained(folder/'model',safe_serialization=True);tok.save_pretrained(folder/'model')
    dump(folder/'metadata.json',metadata)
    del model,optimizer,schedule;gc.collect();torch.cuda.empty_cache()
    return score_path

def main():
    torch.set_num_threads(6);torch.backends.cuda.matmul.allow_tf32=True
    data=get_data()
    for family in ('A7','B7'):
        for fold in data['folds']:
            train_teacher(fold[family],fold['validation'],f'{family[0]}8_fold{fold["fold"]}')
    print('CV_TEACHERS_COMPLETE',flush=True)

if __name__=='__main__':main()
