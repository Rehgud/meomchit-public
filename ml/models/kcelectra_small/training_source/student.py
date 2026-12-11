"""Regularized Small with optional fold-isolated teacher distillation and EMA."""
import copy
import gc
import json
import math
import random
import time
from collections import defaultdict
import numpy as np
import torch
import torch.nn.functional as F
from transformers import AutoTokenizer,AutoModelForSequenceClassification,get_linear_schedule_with_warmup
from common import ROOT,BASE,batch_ids,dump,encode,get_data,logits,metrics,probs,seed_all,threshold,views,sha
from teacher import train_teacher

def symmetric_kl(z1,z2):
    p1=z1.softmax(-1);p2=z2.softmax(-1)
    return .5*((p1*(z1.log_softmax(-1)-z2.log_softmax(-1))).sum(-1)+
               (p2*(z2.log_softmax(-1)-z1.log_softmax(-1))).sum(-1))

def make_batches(rows,batch=32,positive_fraction=.125):
    pos=np.array([i for i,r in enumerate(rows) if r['label']=='1'])
    neg=np.random.permutation([i for i,r in enumerate(rows) if r['label']=='0'])
    by_group=defaultdict(list)
    for i in pos:by_group[rows[i]['group']].append(i)
    groups=sorted(by_group)
    npos=round(batch*positive_fraction);nneg=batch-npos
    steps=math.ceil(len(neg)/nneg);slots=steps*npos
    assert slots>=len(pos)
    # Guarantee every positive row is seen, then oversample source groups equally.
    positive=list(np.random.permutation(pos))
    while len(positive)<slots:
        for g in np.random.permutation(groups):
            positive.append(int(np.random.choice(by_group[g])))
            if len(positive)==slots:break
    batches=[]
    for j in range(steps):
        ix=np.r_[neg[j*nneg:(j+1)*nneg],positive[j*npos:(j+1)*npos]].astype(int)
        np.random.shuffle(ix);batches.append(ix)
    assert set(np.concatenate(batches))==set(range(len(rows)))
    assert sum(sum(rows[i]['label']=='0' for i in b) for b in batches)==len(neg)
    return batches

def student_run(rows,valid,kd,tag,cache,teacher_path=None,final=None):
    cfg=json.loads((ROOT/'reports/protocol.json').read_text(encoding='utf-8'))['student'];seed_all(cfg['seed'])
    assert cfg['max_length']==256, 'Changing the deployed truncation contract requires updating encode and inference together.'
    teacher=None
    if kd:
        assert teacher_path
        target=np.load(teacher_path)
        assert target['uids'].tolist()==[r['uid'] for r in rows]
        teacher=np.stack([target['raw'],target['removed']],axis=1)
    model=AutoModelForSequenceClassification.from_pretrained(BASE,num_labels=2,local_files_only=True,
        hidden_dropout_prob=cfg['dropout'],attention_probs_dropout_prob=cfg['attention_dropout'],
        id2label={0:'normal',1:'smishing'},label2id={'normal':0,'smishing':1}).cuda()
    ema=copy.deepcopy(model).eval()
    for p in ema.parameters():p.requires_grad_(False)
    groups=[]
    for classifier in (False,True):
        for decay in (False,True):
            params=[p for n,p in model.named_parameters()
                    if n.startswith('classifier.')==classifier and
                    (not ('bias' in n or 'LayerNorm.weight' in n))==decay]
            groups.append({'params':params,'lr':cfg['classifier_lr'] if classifier else cfg['encoder_lr'],'weight_decay':cfg['weight_decay'] if decay else 0.})
    optimizer=torch.optim.AdamW(groups)
    nneg=cfg['batch']-round(cfg['batch']*cfg['positive_batch_fraction'])
    steps=math.ceil(sum(r['label']=='0' for r in rows)/nneg)
    scheduler=get_linear_schedule_with_warmup(optimizer,math.ceil(steps*cfg['epochs_max']*cfg['warmup_ratio']),steps*cfg['epochs_max'])
    epochs=final['epoch'] if final else cfg['epochs_max']
    y=np.array([int(r['label']) for r in rows]);human=[i for i,r in enumerate(rows) if r['human']]
    rw=cfg['reliability_weights']
    trust=np.array([rw['human'] if r['human'] else (rw['augmented'] if r['uid'].startswith('augmented_') else rw['auto_original']) for r in rows])
    val_seq=[cache[r['uid']][0] for r in valid]
    yy=[int(r['label']) for r in valid]
    histories=[];global_step=0
    for epoch in range(1,epochs+1):
        start=time.monotonic();model.train();sums=np.zeros(4);seen=0;coverage=set();maxgrad=0.
        for ix in make_batches(rows,cfg['batch'],cfg['positive_batch_fraction']):
            coverage.update(map(int,ix))
            vi=np.array([int(random.random()<cfg['url_dropout']) for _ in ix])
            seq=[cache[rows[i]['uid']][v] for i,v in zip(ix,vi)]
            labels=torch.tensor(y[ix],dtype=torch.long,device='cuda')
            inputs=batch_ids(seq)
            optimizer.zero_grad(set_to_none=True)
            with torch.autocast('cuda',dtype=torch.bfloat16):
                z1=model(**inputs).logits.float();z2=model(**inputs).logits.float()
                ce=.5*(F.cross_entropy(z1,labels,reduction='none',label_smoothing=cfg['label_smoothing'])+
                       F.cross_entropy(z2,labels,reduction='none',label_smoothing=cfg['label_smoothing']))
                consistency=symmetric_kl(z1,z2)
                kl=torch.zeros_like(ce);alpha=torch.zeros_like(ce)
                if kd:
                    tz=torch.tensor(teacher[ix,vi],dtype=torch.float32,device='cuda')
                    temperature=cfg['kd_temperature'];q=(tz/temperature).softmax(-1)
                    kl=.5*(F.kl_div((z1/temperature).log_softmax(-1),q,reduction='none').sum(-1)+
                            F.kl_div((z2/temperature).log_softmax(-1),q,reduction='none').sum(-1))*temperature**2
                    alpha=kd*(tz.argmax(-1)==labels).float()
                reliability=torch.tensor(trust[ix],dtype=torch.float32,device='cuda')
                loss=(reliability*((1-alpha)*ce+alpha*kl+cfg['rdrop_alpha']*consistency)).sum()/reliability.sum()
            assert torch.isfinite(loss)
            loss.backward()
            grad=torch.nn.utils.clip_grad_norm_(model.parameters(),cfg['max_grad_norm'],error_if_nonfinite=True)
            maxgrad=max(maxgrad,float(grad));optimizer.step();scheduler.step();global_step+=1
            decay=min(cfg['ema_decay'],(1+global_step)/(10+global_step))
            with torch.no_grad():
                for ep,p in zip(ema.parameters(),model.parameters()):ep.lerp_(p,1-decay)
                for eb,b in zip(ema.buffers(),model.buffers()):eb.copy_(b)
            sums+=np.array([loss.item(),ce.mean().item(),kl.mean().item(),consistency.mean().item()])*len(ix);seen+=len(ix)
        assert len(coverage)==len(rows)
        entry={'epoch':epoch,'loss':sums[0]/seen,'ce':sums[1]/seen,'kd':sums[2]/seen,'rdrop':sums[3]/seen,
               'seconds':time.monotonic()-start,'steps':global_step,'unique_rows_seen_epoch':len(coverage),
               'max_grad_norm_before_clip':maxgrad,'variants':{}}
        for variant,m in [('raw',model),('ema',ema)]:
            tm=metrics(y[human],probs(logits(m,[cache[rows[i]['uid']][0] for i in human])))
            if valid:
                scores=probs(logits(m,val_seq)).tolist()
                entry['variants'][variant]={'scores':scores,'validation':metrics(yy,scores),'human_training':tm}
            else:
                entry['variants'][variant]={'human_training':tm}
        histories.append(entry);dump(ROOT/f'logs/{tag}.json',histories)
        compact={k:v for k,v in entry.items() if k!='variants'}
        if valid:compact['validation']={v:x['validation'] for v,x in entry['variants'].items()}
        print(json.dumps({'student':tag,**compact}),flush=True)
    if final:
        selected=ema if final['variant']=='ema' else model
        destination=ROOT/'models'/tag
        selected.save_pretrained(destination,safe_serialization=True)
        tok=AutoTokenizer.from_pretrained(BASE,local_files_only=True);tok.save_pretrained(destination)
        dump(destination/'training_config.json',{**cfg,'kd_alpha':kd,'epochs':epochs,'selected_variant':final['variant'],
            'optimizer_steps':global_step,'rows':len(rows),'positives':int(y.sum()),'each_row_seen_each_epoch':True,
            'lr_schedule_horizon_epochs':cfg['epochs_max'],'parameters':sum(p.numel() for p in selected.parameters()),
            'teacher_target_sha256':sha(teacher_path) if kd else None})
        dump(destination/'inference_config.json',{'threshold':final['operating_point']['threshold'],
            'label_mapping':{'0':'normal','1':'smishing'},'max_length':256,'truncation':'head127_tail127',
            'preprocessing':'NFKC; replacement character to space; collapse whitespace; URLs/domains/body retained',
            'single_small_model':True,'score_is_calibrated_probability':False})
    del model,ema,optimizer,scheduler;gc.collect();torch.cuda.empty_cache()
    return histories

def main():
    torch.set_num_threads(6);torch.backends.cuda.matmul.allow_tf32=True
    assert torch.cuda.is_bf16_supported()
    data=get_data();tok=AutoTokenizer.from_pretrained(BASE,local_files_only=True)
    cache={r['uid']:[encode(tok,v) for v in views(r['text'])] for r in data['B7']}
    dump(ROOT/'reports/source_hashes_at_training.json',{p.name:sha(p) for p in (ROOT/'src').glob('*.py')})
    selected={};cfg=json.loads((ROOT/'reports/protocol.json').read_text(encoding='utf-8'))['student']
    for old_family,family in [('A7','A8'),('B7','B8')]:
        choices=[]
        for kd in cfg['kd_alpha_candidates']:
            runs=[]
            for fold in data['folds']:
                tag=f'{family}_kd{kd}_fold{fold["fold"]}'
                path=ROOT/f'logs/{tag}.json'
                if path.exists() and len(json.loads(path.read_text()))==cfg['epochs_max']:
                    history=json.loads(path.read_text())
                else:
                    teacher_path=ROOT/f'teachers/{family}_fold{fold["fold"]}/targets.npz'
                    history=student_run(fold[old_family],fold['validation'],kd,tag,cache,teacher_path)
                runs.append(history)
            y=[int(r['label']) for f in data['folds'] for r in f['validation']]
            for ep in range(cfg['epochs_max']):
                for variant in ('raw','ema'):
                    scores=[p for run in runs for p in run[ep]['variants'][variant]['scores']]
                    m=metrics(y,scores);op=threshold(y,scores)
                    choices.append({'kd_alpha':kd,'epoch':ep+1,'variant':variant,'oof':m,'operating_point':op,
                        'fold_ap':[r[ep]['variants'][variant]['validation']['ap'] for r in runs],
                        'fold_train_ap':[r[ep]['variants'][variant]['human_training']['ap'] for r in runs],
                        'scores':scores,'labels':y})
        apmax=max(c['oof']['ap'] for c in choices)
        shortlist=[c for c in choices if c['oof']['ap']>=apmax-.01]
        best=max(shortlist,key=lambda c:(c['operating_point']['f1'],-c['oof']['log_loss'],-c['epoch']))
        selected[family]=best
        dump(ROOT/f'reports/{family}_cv_selection.json',{'selected':best,'candidates':choices})
        print(json.dumps({'SELECTED':family,**{k:v for k,v in best.items() if k not in ('scores','labels')}}),flush=True)
    dump(ROOT/'reports/locked_selection.json',selected)
    for old_family,family in [('A7','A8'),('B7','B8')]:
        best=selected[family]
        target=train_teacher(data[old_family],[],family+'_full') if best['kd_alpha'] else None
        student_run(data[old_family],[],best['kd_alpha'],family,cache,target,final=best)
    print('A8_B8_TRAINING_COMPLETE; no official test scores used.',flush=True)

if __name__=='__main__':main()
