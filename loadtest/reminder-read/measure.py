# 컨테이너 안 mysqlsh(Python)에서 도는 측정 본체. measure.sh가 실행한다.
# max_execution_time은 저장 프로시저 안의 SELECT에는 적용되지 않아서 클라이언트 루프로 잰다.
import json, os, time

cfg = json.load(open('/tmp/reminder-read.json'))
db, combos = cfg['db'], cfg['combos']          # combos: {"B": sql, ...}, 커서 자리는 {after}
CAP = 30.0
s = mysql.get_classic_session('root:perf@127.0.0.1:3306/' + db)

def rows(sql):
    return [[None if v is None else str(v) for v in r] for r in s.run_sql(sql).fetch_all()]

def explain_rows(sql):
    r = s.run_sql(sql)
    return {'cols': [c.column_label for c in r.get_columns()], 'rows': [[None if v is None else str(v) for v in x] for x in r.fetch_all()]}

# 디스크에서 읽은 양. reads는 필요한 순간에 읽은 페이지만 세고 미리 읽기는 빠져 있어서 pages_read도 함께 본다.
IO = {'bp_reads': 'Innodb_buffer_pool_reads', 'bp_requests': 'Innodb_buffer_pool_read_requests', 'pages_read': 'Innodb_pages_read'}
def io():
    got = dict(rows("SHOW GLOBAL STATUS WHERE Variable_name IN ('%s')" % "','".join(IO.values())))
    return {k: int(got[v]) for k, v in IO.items()}

def run(sql):
    ids, after, calls, qsum, first, capped = [], 0, 0, 0.0, None, False
    start = time.perf_counter()
    while True:
        left = int((CAP - (time.perf_counter() - start)) * 1000)
        if left <= 0:                           # 0은 "제한 없음"이라 보내지 않는다
            capped = True
            break
        s.run_sql('SET SESSION max_execution_time = %d' % left)
        t = time.perf_counter()
        try:
            got = [r[0] for r in s.run_sql(sql.replace('{after}', str(after))).fetch_all()]
        except Exception as e:
            if getattr(e, 'code', None) == 3024 or '3024' in str(e) or 'maximum statement execution time' in str(e):
                capped = True
                break
            raise
        d = time.perf_counter() - t
        calls += 1
        qsum += d
        first = d if first is None else first
        if not got:
            break
        ids += got
        after = got[-1]
    return {'wall_ms': (time.perf_counter() - start) * 1000, 'query_ms': qsum * 1000, 'calls': calls,
            'first_ms': None if first is None else first * 1000, 'capped': capped, 'picked': len(ids)}, ids

def emit(o):
    print('@@' + json.dumps(o, ensure_ascii=False), flush=True)   # measure.sh가 @@ 줄만 모은다

emit({'k': 'env', 'db': db, 'host': rows('SELECT @@hostname, @@port, VERSION(), DATABASE(), NOW()'),
      'vars': rows("SHOW VARIABLES WHERE Variable_name IN ('innodb_buffer_pool_size','innodb_flush_log_at_trx_commit','innodb_redo_log_capacity','log_bin','time_zone','transaction_isolation','optimizer_switch','join_buffer_size','sort_buffer_size','tmp_table_size','max_heap_table_size','internal_tmp_mem_storage_engine','eq_range_index_dive_limit','innodb_stats_persistent','innodb_stats_persistent_sample_pages','innodb_stats_auto_recalc','optimizer_prune_level','optimizer_search_depth','innodb_adaptive_hash_index','innodb_io_capacity','innodb_buffer_pool_instances','innodb_flush_method','innodb_read_io_threads','innodb_read_ahead_threshold','temptable_max_ram')"),
      'index': rows('SHOW INDEX FROM settlement_members')})
rows('ANALYZE TABLE settlement_members, settlements, appointment_members, members')
emit({'k': 'data',
      'total': rows("SELECT COUNT(*), SUM(request_status='PENDING'), MIN(settlement_member_id), MAX(settlement_member_id) FROM settlement_members"),
      'targets': rows("SELECT COUNT(*) FROM settlement_members sm JOIN settlements s USING (settlement_id) JOIN appointment_members am ON am.appointment_member_id = sm.appointment_member_id JOIN members m ON m.member_id = am.member_id WHERE sm.request_status='PENDING' AND sm.deleted_at IS NULL AND sm.reminder_count < 3 AND sm.last_reminded_at IS NULL AND s.settlement_status='REQUESTED' AND s.deleted_at IS NULL AND s.created_at < '2004-06-13' AND m.member_status='ACTIVE' AND m.deleted_at IS NULL"),
      'per_settlement': rows("SELECT c, COUNT(*) FROM (SELECT COUNT(*) c FROM settlement_members GROUP BY settlement_id) x GROUP BY c"),
      'settlements': rows("SELECT settlement_status, COUNT(*) FROM settlements GROUP BY 1"),
      'deciles': rows("SELECT FLOOR((settlement_member_id - lo) * 10 / (hi - lo + 1)) + 1 AS d, COUNT(*), SUM(request_status='PENDING'), ROUND(100*AVG(request_status='PENDING'),3) FROM settlement_members, (SELECT MIN(settlement_member_id) lo, MAX(settlement_member_id) hi FROM settlement_members) x GROUP BY d ORDER BY d"),
      'stats': rows("SELECT table_name, index_name, stat_name, stat_value, sample_size FROM mysql.innodb_index_stats WHERE database_name=DATABASE() AND table_name IN ('settlement_members','settlements') AND stat_name LIKE 'n_diff%' ORDER BY 1,2,3"),
      'sizes': rows("SELECT table_name, index_name, stat_value * @@innodb_page_size FROM mysql.innodb_index_stats WHERE database_name=DATABASE() AND stat_name='size' AND table_name IN ('settlement_members','settlements','appointment_members','members') ORDER BY 1, 3 DESC"),
      'nrows': rows("SELECT table_name, n_rows FROM mysql.innodb_table_stats WHERE database_name=DATABASE() ORDER BY 1")})

# 시드·ANALYZE 뒤의 쓰기 정리(더티 페이지 flush, purge)가 측정과 겹치지 않게 잠잠해질 때까지 기다린다.
def settle():
    return [int(rows("SHOW GLOBAL STATUS LIKE 'Innodb_buffer_pool_pages_dirty'")[0][1]),
            int(rows("SELECT COUNT FROM information_schema.innodb_metrics WHERE NAME='trx_rseg_history_len'")[0][0])]
before, t0 = settle(), time.perf_counter()
while time.perf_counter() - t0 < 300 and (settle()[0] > 100 or settle()[1] > 100):
    time.sleep(2)
time.sleep(5)
emit({'k': 'settle', 'before': before, 'after': settle(), 'sec': round(time.perf_counter() - t0)})

names = list(combos)
ref = {}
for rnd in range(4):                            # 0 = 워밍업(버림), 1~3 = 측정. 회차마다 순서를 한 칸씩 돌린다.
    order = names[rnd:] + names[:rnd]
    for n in order:
        io0 = io()
        r, ids = run(combos[n])
        r.update({k: v - io0[k] for k, v in io().items()})
        longest = max(ref.values(), key=len) if ref else ids
        k = min(len(ids), len(longest))
        r['same_rows'] = ids[:k] == longest[:k]
        ref[n] = ids if len(ids) > len(ref.get(n, [])) else ref[n]
        r.update(k='run', combo=n, round=rnd, order=''.join(order))
        emit(r)

s.run_sql('SET SESSION max_execution_time = 300000')
ids = max(ref.values(), key=len)
for n in names:
    emit({'k': 'explain', 'combo': n, 'first': explain_rows('EXPLAIN ' + combos[n].replace('{after}', '0')),
          'analyze': rows('EXPLAIN ANALYZE ' + combos[n].replace('{after}', '0'))[0][0],
          # 커서가 뒤로 가면 계획이 바뀔 수 있어 대상의 5% 간격으로 첫 테이블과 인덱스를 남긴다.
          'later': [[p, explain_rows('EXPLAIN ' + combos[n].replace('{after}', str(ids[len(ids) * p // 100 - 1])))['rows'][0]] for p in range(5, 100, 5)]})
emit({'k': 'done'})
