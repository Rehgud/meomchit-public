import json
import zipfile
from common import ROOT,OLD,sha

def main():
    report=json.loads((ROOT/'reports/final_evaluation.json').read_text(encoding='utf-8'));m=report['models']
    lines=['# A8·B8 핵심 결과','',
        '동일한 공식 평가 326건(정상 238·스미싱 88). 네 모델의 저장 가중치를 모두 재로드하여 같은 FP32 추론·float64 softmax·AP 계산으로 비교했다. 아래는 각 모델이 평가 전에 정한 운영 임계값 기준이다.',
        '', '| 모델 | 정밀도 | 재현율 | F1 | AP | 오탐률 | 탐지/88 · 오탐/238 |',
        '|---|---:|---:|---:|---:|---:|---:|']
    for n in ('A7','A8','B7','B8'):
        r=m[n]['operating'];lines.append(f"| {n} | {r['precision']*100:.2f}% | {r['recall']*100:.2f}% | {r['f1']*100:.2f}% | {r['ap']*100:.2f}% | {r['fpr']*100:.2f}% | {r['tp']} · {r['fp']} |")
    old_b,new_b=m['B7']['operating'],m['B8']['operating']
    lines+=['',f"**결론:** B8은 B7보다 재현율 {(new_b['recall']-old_b['recall'])*100:+.2f}%p, F1 {(new_b['f1']-old_b['f1'])*100:+.2f}%p, AP {(new_b['ap']-old_b['ap'])*100:+.2f}%p 개선됐다. 다만 오탐은 {old_b['fp']}→{new_b['fp']}건으로 늘었다.",
        'A8의 개선 폭은 작고 F1 차이의 신뢰구간에 0이 포함된다. 또한 공통 임계값 0.5에서는 A8 F1이 81.33→75.18%로 하락한다. 따라서 모든 조건에서 우월하다는 뜻은 아니다.',
        'B8의 남은 미탐 12건 중 11건은 현재 정규식에서 URL이 검출되지 않은 메시지다. 이 유형의 취약점은 남아 있다.']
    lines+=['','## 친구와의 차이·이전 부족점','',
        '- 친구 계획은 Base(이번 로컬 교사 109,082,882 파라미터), 우리 배포 대상은 Small(약 1,660만)이다. 모델·사전학습 체크포인트가 다르다. 친구의 실제 코드·가중치·평가셋 해시·AP가 없어 격차 원인을 하나로 확정할 수 없다.',
        '- 공통 임계값 0.5에서 친구 원본은 재현율 65.9%/F1 79.5%, A7은 69.32%/81.33%로 원본에서는 우리가 뒤처지지 않는다(정밀도는 친구 100%, A7 98.39%). 큰 격차는 친구 증강 89.8%/94.6% vs B7 65.91%/79.45%이다. 친구의 평가셋 임계값 최적화 결과와는 구분한다.',
        '- 같은 0.5 기준에서 새 B8은 재현율 86.36%/F1 91.57%로, 친구가 보고한 증강 결과와의 차이는 약 3.44/3.03%p이다. 친구 평가셋 해시가 없어 완전히 동일한 조건의 재현 비교로 단정하지 않는다.',
        '- A7/B7 학습 AP 평균 약 99% vs 내부 OOF 약 74%로 일반화 격차가 컸다. 양성 25% 복원추출은 소수 양성을 반복했고, 일부 정상 행은 최종 학습에 노출되지 않았다. 후보·epoch를 AP 최우선으로만 고른 점도 저오탐 F1과 일치하지 않을 수 있다.',
        '- 증강으로 양성은 82→118행이지만 현재 원문·근사중복 연결 그룹은 79→84개다. 변형을 늘리는 것과 새로운 스미싱 유형을 확보하는 것은 다르며, 이 제한은 파라미터만으로 해소할 수 없다.',
        '- Small 토크나이저 기준 B 학습 양성 118건 중 23건이 본문 254토큰을 초과한다. head/tail 절단으로 긴 본문 중간 문맥은 손실될 수 있다. 이번에는 A7/B7과 같은 256토큰을 유지했으며, 더 긴 입력의 성능·Android 속도 절충은 검증하지 않았다.',
        '', '## 이번 변경과 선택','',
        '- 원본/공식 전처리/분할/평가셋 유지: A8=원본 4,982행(양성82), B8=원본+허용 증강 6,525행(양성118). 모든 행을 매 epoch 사용하고 정상은 비복원, 양성은 최초 전수 노출 후 원문 그룹별 균형 추출(배치 양성 12.5%).',
        '- [R-Drop](https://arxiv.org/abs/2106.14448)·label smoothing·EMA와 [Base→Small 지식 증류](https://arxiv.org/abs/1503.02531)를 비교. 교사도 각 검증 그룹을 제외해 학습했다. 공식 평가 점수로 후보/임계값을 수정하지 않았다. 최종은 단일 Small이며 추가 언어 사전학습은 하지 않았다.',
        '', '| 항목 | A8 | B8 |','|---|---|---|']
    for label,key in [('epoch','epochs'),('선택 가중치','selected_variant'),('증류 비중','kd_alpha'),('encoder LR','encoder_lr'),('classifier LR','classifier_lr'),('batch','batch'),('weight decay','weight_decay'),('dropout','dropout'),('label smoothing','label_smoothing'),('R-Drop','rdrop_alpha'),('URL dropout','url_dropout'),('step','optimizer_steps')]:
        lines.append(f"| {label} | {m['A8']['config'].get(key)} | {m['B8']['config'].get(key)} |")
    lines.append(f"| 임계값 | {m['A8']['operating']['threshold']:.6f} | {m['B8']['operating']['threshold']:.6f} |")
    lines+=['','공통: 최대 256토큰(head127+tail127), seed42, clip1.0, EMA decay0.99, 증류 temperature3, 최대5 epoch 중 그룹 3-fold 선택. LR 스케줄은 선택 epoch 수가 아니라 **5 epoch 기준**으로 유지하고, warmup은 그 전체 step의 10%이다(A8 88 step, B8 115 step). 라벨 신뢰도 손실 가중치는 사람 검수1.0/자동 원본0.8/자동 증강0.6이며 라벨은 바꾸지 않았다. 최고 OOF AP의 1%p 이내 후보 중 오탐률≤2% 조건의 F1을 우선했다. B8 교사는 Base를 B 학습셋에만 4 epoch 파인튜닝(LR2e-5, microbatch16×누적2, 가중 CE)했으며 배포에는 필요 없다.','']
    for n in ('A8','B8'):
        c=m[n]['cv'];o=m[n]['operating'];sub=m[n]['subgroups']['no_url_by_same_regex']
        ci=report['paired_delta_95ci'][n[0]+'7_to_'+n]['f1']
        lines.append(f"- {n}: OOF AP {c['oof']['ap']*100:.2f}%, fold 학습 AP 평균 {sum(c['fold_train_ap'])/3*100:.2f}%. URL 미검출 스미싱(같은 정규식 기준) {sub['caught']}/{sub['total']} 탐지. 이전 대비 F1 변화의 그룹 bootstrap 95% 구간 {ci[0]*100:+.2f}~{ci[1]*100:+.2f}%p.")
        previous=m[n[0]+'7']['cv']
        old_gap=sum(previous['fold_train_AP'])/3-previous['oof']['ap']
        new_gap=sum(c['fold_train_ap'])/3-c['oof']['ap']
        lines.append(f"  학습–OOF AP 격차: {old_gap*100:.2f}→{new_gap*100:.2f}%p. 이 값은 일반화 격차의 진단 지표이지, 과적합 해소를 보증하는 수치는 아니다.")
    lines+=['','### 공통 임계값 0.5 비교','', '| 모델 | 정밀도 | 재현율 | F1 | 오탐률 |','|---|---:|---:|---:|---:|']
    for n in ('A7','A8','B7','B8'):
        r=m[n]['fixed_05'];lines.append(f"| {n} | {r['precision']*100:.2f}% | {r['recall']*100:.2f}% | {r['f1']*100:.2f}% | {r['fpr']*100:.2f}% |")
    lines+=['','**한계:** 무과적합·큰 폭의 향상·실서비스 오탐 0%를 보장하지 않는다. 공식 평가셋은 과거부터 반복 사용한 개발 벤치마크이며 완전히 새로운 외부 시험이 아니다. Android 변환·양자화·실기기 속도는 별도 검증 대상이다. 점수는 보정된 실제 스미싱 확률이 아니다.',
        '', 'ZIP에는 `models/A8`, `models/B8`, 토크나이저·설정·요약·집계 결과 JSON과 `predict_message.py`를 포함하며 원본 메시지/교사 가중치는 제외한다. 실행: `python predict_message.py --model models/B8 --text "분석할 메시지"` (`torch`, `transformers` 필요). 반드시 `inference_config.json`의 임계값을 함께 적용한다. 단순 argmax(0.5)는 위 운영 성능표와 다르다.','']
    summary=ROOT/'A8_B8_summary.md';summary.write_text('\n'.join(lines),encoding='utf-8')
    archive=ROOT/'A8_B8_models_and_summary.zip'
    files=[summary,ROOT/'src/predict_message.py',ROOT/'reports/final_evaluation.json',ROOT/'reports/protocol.json']
    files+=list((ROOT/'models/A8').glob('*'))+list((ROOT/'models/B8').glob('*'))
    with zipfile.ZipFile(archive,'w',compression=zipfile.ZIP_DEFLATED,compresslevel=1) as z:
        for p in files:
            if p.is_file():z.write(p,'predict_message.py' if p.name=='predict_message.py' else p.relative_to(ROOT).as_posix())
    with zipfile.ZipFile(archive) as z:
        assert z.testzip() is None
        assert 'models/A8/model.safetensors' in z.namelist() and 'models/B8/model.safetensors' in z.namelist()
        assert not any(n.startswith('teachers/') or n.startswith('data/') or n.endswith('.csv') for n in z.namelist())
    print(json.dumps({'archive':str(archive),'size_mib':archive.stat().st_size/2**20,'sha256':sha(archive)}))

if __name__=='__main__':main()
