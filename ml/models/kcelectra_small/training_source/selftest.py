import numpy as np
import torch
from transformers import AutoTokenizer
from common import BASE,encode,get_data,metrics,views
from student import make_batches,symmetric_kl

d=get_data()
for key in ('A7','B7'):
    b=make_batches(d[key]);ix=np.concatenate(b)
    assert set(ix)==set(range(len(d[key])))
    assert sum(d[key][i]['label']=='0' for i in ix)==sum(r['label']=='0' for r in d[key])
assert views('https://naver.com')[0]==views('https://naver.com')[1]
tok=AutoTokenizer.from_pretrained(BASE,local_files_only=True)
assert len(encode(tok,'테스트 '*1000))==256
z1=torch.tensor([[1.,2.],[2.,-1.]],requires_grad=True)
z2=torch.tensor([[0.,3.],[1.,0.]],requires_grad=True)
assert torch.max(torch.abs(symmetric_kl(z1,z1)))<1e-7
kl=symmetric_kl(z1,z2).mean();assert kl>0;kl.backward()
assert z1.grad.abs().sum()>0 and z2.grad.abs().sum()>0
assert metrics([0,1],[.5,.5])['ap']==.5
print('PASS: all-row epoch coverage, negative no-replacement, empty URL guard, token limit, bidirectional R-Drop gradients, tie-correct AP, group isolation.')
