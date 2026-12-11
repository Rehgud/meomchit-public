import argparse
import json
import re
import unicodedata
from pathlib import Path
import torch
from transformers import AutoTokenizer,AutoModelForSequenceClassification

def main():
    ap=argparse.ArgumentParser();ap.add_argument('--model',type=Path,required=True);ap.add_argument('--text',required=True)
    args=ap.parse_args();torch.set_num_threads(4)
    tok=AutoTokenizer.from_pretrained(args.model,local_files_only=True)
    model=AutoModelForSequenceClassification.from_pretrained(args.model,local_files_only=True).eval()
    c=json.loads((args.model/'inference_config.json').read_text(encoding='utf-8'))
    t=re.sub(r'\s+',' ',unicodedata.normalize('NFKC',args.text).replace('\ufffd',' ')).strip()
    ids=tok.encode(t,add_special_tokens=False,truncation=False,verbose=False)
    if len(ids)>254:ids=ids[:127]+ids[-127:]
    x=torch.tensor([[tok.cls_token_id]+ids+[tok.sep_token_id]])
    with torch.inference_mode():
        score=model(input_ids=x,attention_mask=torch.ones_like(x),token_type_ids=torch.zeros_like(x)).logits.softmax(-1)[0,1].item()
    print(json.dumps({'smishing_score':score,'threshold':c['threshold'],'prediction':int(score>=c['threshold'])}))

if __name__=='__main__':main()
