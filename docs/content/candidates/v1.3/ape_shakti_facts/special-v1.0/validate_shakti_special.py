#!/usr/bin/env python3
# Python 3.6+; no network, database, or production changes.
import argparse
import json
from collections import Counter
from pathlib import Path
from urllib.parse import urlparse

CATEGORIES = ['Полиграфия','Мир животных','Космос','Наука и природа','История изобретений']
REQUIRED = {'id','category','text','shakti_comment','source_url','reviewed_on'}

def main():
    p=argparse.ArgumentParser()
    p.add_argument('--file',required=True)
    p.add_argument('--ordinary',help='Optional v1.3 ordinary seed for exact-text comparison')
    a=p.parse_args()
    doc=json.loads(Path(a.file).read_text(encoding='utf-8'))
    facts=doc['facts']
    assert doc['schema_version']==1 and doc['status']=='draft'
    assert len(facts)==15 and doc['collection']=='Особые факты профессора Шакти'
    assert [f['id'] for f in facts]==['SHK-SP-%03d'%n for n in range(1,16)]
    assert len({f['id'] for f in facts})==15
    counts=Counter(f['category'] for f in facts)
    assert all(counts[c]==3 for c in CATEGORIES) and len(counts)==5
    assert len({f['text'].lower().strip() for f in facts})==15
    for fact in facts:
        assert set(fact)==REQUIRED, 'unexpected fields for '+fact['id']
        assert 20<=len(fact['text'])<=340, fact['id']+' text length'
        assert 10<=len(fact['shakti_comment'])<=220, fact['id']+' comment length'
        parsed=urlparse(fact['source_url'])
        assert parsed.scheme=='https' and parsed.netloc, fact['id']+' URL'
    if a.ordinary:
        base=json.loads(Path(a.ordinary).read_text(encoding='utf-8'))
        base_texts={f['text'].lower().strip() for f in base['facts']}
        assert not base_texts.intersection({f['text'].lower().strip() for f in facts})
        print('ORDINARY EXACT-TEXT DUPLICATES: NONE (semantic review still needed)')
    print('JSON: PASS')
    print('SPECIAL FACTS: 15')
    for cat in CATEGORIES:
        print('%s: %s'%(cat,counts[cat]))
    print('IDS: UNIQUE')
    print('FACT + SHAKTI COMMENT + SOURCE: PRESENT')
    print('STATUS: draft; NOT integrated')

if __name__=='__main__':
    main()
