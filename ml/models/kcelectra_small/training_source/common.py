import hashlib
import json
import math
import os
import random
import re
import unicodedata
from pathlib import Path

os.environ.setdefault('CUBLAS_WORKSPACE_CONFIG', ':4096:8')

import numpy as np
import torch
from sklearn.metrics import average_precision_score, confusion_matrix, log_loss

ROOT=Path(__file__).resolve().parents[1]
OLD=ROOT.parent/'kcelectra_small_official_a7b7_v7'
BASE='beomi/KcELECTRA-small-v2022'
TEACHER='beomi/KcELECTRA-base'
URL=re.compile(r'(?i)(?:https?://|www\.)[^\s<>]+|(?:[a-z0-9-]+\.)+(?:com|co\.kr|kr|net|org|me|us|io|ly|to|xyz|app)(?:/[^\s<>]*)?')

def dump(path,obj):
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_text(json.dumps(obj,ensure_ascii=False,indent=2),encoding='utf-8')

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def seed_all(seed=42):
    random.seed(seed);np.random.seed(seed);torch.manual_seed(seed);torch.cuda.manual_seed_all(seed)
    torch.use_deterministic_algorithms(True)
    torch.backends.cudnn.benchmark=False
    torch.backends.cudnn.deterministic=True
    torch.backends.cuda.matmul.allow_tf32=False
    torch.backends.cudnn.allow_tf32=False

def normalize(text):
    return re.sub(r'\s+',' ',unicodedata.normalize('NFKC',text).replace('\ufffd',' ')).strip()

def views(text):
    clean=normalize(text)
    removed=normalize(URL.sub(' ',clean))
    return clean, removed if removed else clean

def encode(tok,text):
    ids=tok.encode(normalize(text),add_special_tokens=False,truncation=False,verbose=False)
    if len(ids)>254: ids=ids[:127]+ids[-127:]
    return [tok.cls_token_id]+ids+[tok.sep_token_id]

def batch_ids(seq,device='cuda'):
    n=math.ceil(max(map(len,seq))/8)*8
    # Build on CPU once instead of launching one tiny CUDA copy per row.
    ids=torch.zeros((len(seq),n),dtype=torch.long)
    mask=torch.zeros_like(ids)
    for i,s in enumerate(seq):
        ids[i,:len(s)]=torch.tensor(s);mask[i,:len(s)]=1
    return {'input_ids':ids.to(device),'attention_mask':mask.to(device),'token_type_ids':torch.zeros_like(ids).to(device)}

@torch.inference_mode()
def logits(model,seq,batch=32):
    model.eval();out=[]
    for start in range(0,len(seq),batch):
        out.append(model(**batch_ids(seq[start:start+batch])).logits.float().cpu().numpy())
    return np.concatenate(out)

def probs(z):
    z=np.asarray(z,dtype=np.float64);z=z-z.max(-1,keepdims=True)
    e=np.exp(z);return (e/e.sum(-1,keepdims=True))[:,1]

def metrics(y,p,t=.5):
    y=np.asarray(y,int);p=np.asarray(p,float)
    tn,fp,fn,tp=map(int,confusion_matrix(y,p>=t,labels=[0,1]).ravel())
    return dict(threshold=float(t),tp=tp,fp=fp,fn=fn,tn=tn,precision=tp/max(tp+fp,1),recall=tp/max(tp+fn,1),
                f1=2*tp/max(2*tp+fp+fn,1),ap=float(average_precision_score(y,p)),fpr=fp/max(tn+fp,1),
                log_loss=float(log_loss(y,np.clip(p,1e-7,1-1e-7),labels=[0,1])))

def threshold(y,p):
    scores=[metrics(y,p,t) for t in np.r_[np.unique(p),1.000001]]
    return max((m for m in scores if m['fpr']<=.02),key=lambda m:(m['f1'],m['precision'],m['threshold']))

def get_data():
    protocol=json.loads((ROOT/'reports/protocol.json').read_text(encoding='utf-8'))
    assert sha(ROOT/'data/training.json')==protocol['training_sha256'], 'Training inputs changed after protocol creation.'
    data=json.loads((ROOT/'data/training.json').read_text(encoding='utf-8'))
    for f in data['folds']:
        vg={r['group'] for r in f['validation']}
        for name in ('A7','B7'):
            assert vg.isdisjoint(r['group'] for r in f[name])
    return data
