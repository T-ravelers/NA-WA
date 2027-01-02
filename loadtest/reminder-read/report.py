# measure.sh가 남긴 .jsonl 하나를 마크다운으로 바꾼다. 사용: python3 report.py <파일> [제목]
import json, statistics, sys
L = [json.loads(x) for x in open(sys.argv[1], encoding='utf-8')]
g = lambda k: [x for x in L if x['k'] == k]
assert g('done'), '측정이 끝까지 돌지 않았다'
env, data, sql = g('env')[0], g('data')[0], g('sql')[0]
pend = int(data['total'][0][1]); need = pend // 100 + 1
out = ['## ' + (sys.argv[2] if len(sys.argv) > 2 else env['db']), '',
       f"- DB `{env['db']}`, 전체 {int(data['total'][0][0]):,}건, 미납 {pend:,}건, 그중 리마인더 대상 {int(data['targets'][0][0]):,}건",
       f"- 정산당 구성원 수(인원, 정산 수): {data['per_settlement']}, 정산 상태: {data['settlements']}",
       '- 번호 10등분 구간별 미납 건수(미납률 %): ' + ' / '.join(f"{int(d[2]):,} ({float(d[3]):g})" for d in data['deciles']),
       f"- 맥 잠자기: {g('sleep')[0]['count']}회, 측정 {g('sleep')[0]['from']} ~ {g('sleep')[0]['to'][11:]}", '',
       '| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |',
       '| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |']
for c in sql['combos']:
    r = sorted((x for x in g('run') if x['combo'] == c and x['round']), key=lambda x: x['round'])
    assert len(r) == 3 and all(x['same_rows'] for x in g('run')), '결과 행이 다르다'
    for x in r:
        assert x['capped'] or (x['picked'] == pend and x['calls'] == need), x
    avg = [x['query_ms'] / x['calls'] if x['calls'] else None for x in r]
    a = statistics.median([v for v in avg if v is not None]) if any(avg) else None
    cap = [x['capped'] for x in r]
    f = [x['first_ms'] for x in r if x['first_ms'] is not None]
    out.append('| ' + ' | '.join([c, *('중단' if x['capped'] else f"{x['wall_ms']/1000:.3f}" for x in r),
        '30초 초과' if sum(cap) >= 2 else f"{statistics.median(x['wall_ms'] for x in r)/1000:.3f}",
        '·'.join(f"{x['calls']:,}" for x in (r if any(cap) else r[:1])) + f" / {need:,}",
        '끝난 호출 없음' if a is None else f"{a:.3f}", f"{statistics.median(f):.2f}" if f else '-',
        '30초 초과로 중단' if all(cap) else ('일부 회차 중단' if any(cap) else '완료, 행 수 = 미납 건수'),
        (f"약 {a*need/1000:,.0f}초" if a else '알 수 없음') if any(cap) else '-']) + ' |')
out += ['', '실행 순서(워밍업 → 3회): ' + ' → '.join(dict.fromkeys(x['order'] for x in g('run'))), '',
        '호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): ' + ', '.join(
            c + ' ' + '/'.join(f"{x['query_ms']/1000:.3f}" for x in g('run') if x['combo'] == c and x['round']) for c in sql['combos']), '']
if 'bp_reads' in g('run')[0]:                  # 이 항목이 없던 때의 결과 파일도 읽는다
    out += ['디스크 읽기(3회). 괄호는 캐시에 없어 디스크로 간 비율이다.', '',
            '| 조합 | Innodb_buffer_pool_reads | Innodb_buffer_pool_read_requests | Innodb_pages_read(미리 읽기 포함) |', '| --- | --- | --- | --- |']
    for c in sql['combos']:
        r = [x for x in g('run') if x['combo'] == c and x['round']]
        out.append(f"| {c} | " + ' | '.join([' · '.join(f"{x['bp_reads']:,} ({100*x['bp_reads']/max(1, x['bp_requests']):.2f}%)" for x in r),
            *(' · '.join(f"{x[k]:,}" for x in r) for k in ('bp_requests', 'pages_read'))]) + ' |')
    out.append('')
def tbl(e):
    return ['| ' + ' | '.join(e['cols']) + ' |', '|' + ' --- |' * len(e['cols'])] + ['| ' + ' | '.join('NULL' if v is None else v.replace('|', '\\|') for v in r) + ' |' for r in e['rows']]
for e in g('explain'):
    out += [f"#### {e['combo']} — EXPLAIN (커서 0)", '', *tbl(e['first']), '', f"#### {e['combo']} — EXPLAIN ANALYZE (커서 0)", '', '```text', e['analyze'].rstrip(), '```', '']
    col = {n: i for i, n in enumerate(e['first']['cols'])}
    sig = lambda x: f"{x[col['table']]}({x[col['type']]}, {x[col['key']] or 'NULL'})"
    flips = [f"0%부터 {sig(e['first']['rows'][0])}"]
    for p, x in e['later']:
        if not flips[-1].endswith(' ' + sig(x)):
            flips.append(f"{p}%부터 {sig(x)}")
    out += ['커서 위치별 첫 테이블: ' + ' → '.join(flips), '']
print('\n'.join(out))
