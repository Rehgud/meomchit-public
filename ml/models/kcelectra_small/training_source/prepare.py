"""Reuse the audited official data/splits unchanged; no CSV authoring or relabeling."""
import json
import shutil
from common import ROOT,OLD,dump,sha

def main():
    (ROOT/'data').mkdir(parents=True,exist_ok=True)
    for name in ('training.json','manifest.json'):
        shutil.copy2(OLD/'data'/name,ROOT/'data'/name)
    hashes={str(p):sha(p) for p in [OLD/'data/training.json',OLD/'pipeline/ml/data/_build/eval.csv']}
    for family in ('A7','B7'):
        for p in (OLD/'models'/family).glob('*'):
            if p.is_file():hashes[str(p)]=sha(p)
    dump(ROOT/'data/immutable_inputs.json',hashes)
    data=json.loads((ROOT/'data/training.json').read_text(encoding='utf-8'))
    assert len(data['A7'])==4982 and len(data['B7'])==6525
    assert sum(int(r['label']) for r in data['A7'])==82
    assert sum(int(r['label']) for r in data['B7'])==118
    dump(ROOT/'reports/protocol.json',{
        'families':{'A8':'A7 original 4982/82 positive','B8':'B7 original+allowed augmented 6525/118 positive'},
        'eval_sha256':hashes[str(OLD/'pipeline/ml/data/_build/eval.csv')],
        'training_sha256':sha(ROOT/'data/training.json'),
        'teacher':{'base':'beomi/KcELECTRA-base','epochs':4,'lr':2e-5,'batch':16,'accumulation':2,'weight_decay':.01,
                   'loss':'standard class-weighted mean CE','seed':42,'teacher_labels':'fold-training rows only; no official eval'},
        'student':{'base':'beomi/KcELECTRA-small-v2022','epochs_max':5,'encoder_lr':2e-5,'classifier_lr':5e-5,'batch':32,
                   'positive_batch_fraction':.125,'positive_sampling':'uniform source group, then uniform row',
                   'negative_sampling':'each negative once per epoch, without replacement',
                   'weight_decay':.03,'dropout':.2,'attention_dropout':.1,'label_smoothing':.02,'rdrop_alpha':.5,
                   'url_dropout':.05,'ema_decay':.99,'kd_alpha_candidates':[0.,.35],'kd_temperature':3.,
                   'kd_gate':'only when teacher argmax agrees with existing hard label',
                   'reliability_weights':{'human':1.,'auto_original':.8,'augmented':.6},
                   'max_length':256,'warmup_ratio':.1,'max_grad_norm':1.,'seed':42},
        'selection':'Candidates within 0.01 of best pooled OOF AP, then highest F1 under OOF FPR <=2%; ties by lower loss, earlier epoch.',
        'evaluation':'Freeze both candidates/epochs/EMA choice/thresholds before official inference; also report fixed0.5 and legacy operating points.',
        'limitations':'Historically reused official benchmark; no claim of fresh external test, zero overfit, or Android latency verification.',
        'references':['https://arxiv.org/abs/1503.02531','https://arxiv.org/abs/2106.14448']})
    print('Data and protocol ready; original files unchanged.')

if __name__=='__main__':main()
