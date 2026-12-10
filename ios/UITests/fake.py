"""Stand-in for Google, Firebase and Firestore. GET /mode/<name> changes how it answers; GET /log lists the calls."""
import hashlib, http.server, json, sys, time, datetime
golden = json.load(open('/tmp/ringwise-golden.json'))
mode = 'ok'; log = []
def alarm(id, label, rule, start='2026-01-01', enabled=True, zone='America/New_York', **k):
    p = {"format": "com.rohitvarma.ringwise.sync.alarm", "schemaVersion": 1, "alarm": {"id": id, "label": label, "enabled": enabled,
        "schedule": {"zoneId": zone, "startDate": start, "endDateInclusive": k.get('end'), "maxOccurrences": k.get('max'), "excludedDates": [], "rule": rule},
        "rotationPlan": k.get('plan'), "rotationPosition": k.get('pos', 0), "googleTaskLink": None, "wakeConfirmationMode": "USE_APP_SETTING", "revision": 3,
        "createdAt": "2026-01-01T00:00:00Z", "updatedAt": "2026-01-01T00:00:00Z"}}
    return id, json.dumps(p, separators=(',', ':'))
def rec(id, text, rev=3, **k):
    f = {"schemaVersion": {"integerValue": "1"}, "recordId": {"stringValue": id}, "revision": {"integerValue": str(rev)}, "baseRevision": {"nullValue": None},
         "deleted": {"booleanValue": text is None}, "payload": {"stringValue": text} if text else {"nullValue": None},
         "payloadHash": {"stringValue": hashlib.sha256(text.encode()).hexdigest()} if text else {"nullValue": None}, "commandId": {"stringValue": "c"}, "deviceId": {"stringValue": "d"},
         "clientUpdatedAt": {"timestampValue": "2026-01-01T00:00:00Z"}, "serverUpdatedAt": {"timestampValue": "2026-01-01T00:00:00Z"}}
    f.update(k)
    return {"name": f"projects/example-firebase-project/databases/(default)/documents/users/u1/alarms/{id}", "fields": f}
D = lambda t, n=1: {"type": "daily", "time": t, "everyDays": n}
N = lambda t, o, d, s=0: {"type": "monthly", "time": t, "everyMonths": 1, "pattern": {"type": "nthWeekdayShifted" if s else "nthWeekday", "ordinal": o, "dayOfWeek": d, **({"dayOffset": s} if s else {})}}
A = [alarm('a1', 'Morning walk', D('06:30')), alarm('a2', 'Lunch', {"type": "weekly", "time": "12:30", "days": ["MONDAY", "WEDNESDAY", "FRIDAY"], "everyWeeks": 1}),
     alarm('a3', 'Change the water filter under the kitchen sink and write the date on the new one', N('09:00', 2, 'SATURDAY')), alarm('a4', 'Second weekend, Sunday', N('09:00', 2, 'SATURDAY', 1)),
     alarm('a5', 'Evening reading', D('20:15')), alarm('a6', 'Water the plants', D('17:45', 3)),
     alarm('a7', 'Rent', {"type": "monthly", "time": "10:00", "everyMonths": 1, "pattern": {"type": "dayOfMonth", "day": 31, "overflowPolicy": "CLAMP_TO_LAST_DAY"}}),
     alarm('a8', 'Stretch', D('23:30'), plan={"advanceMode": "EACH_OCCURRENCE", "steps": [{"id": "1", "title": "Neck and shoulders", "details": None, "repeatCount": 1}, {"id": "2", "title": "Back", "details": None, "repeatCount": 1}]}, pos=1),
     alarm('a9', 'Old reminder', {"type": "once", "date": "2026-03-01", "time": "10:00"}), alarm('a10', 'Holiday wake-up', D('05:00'), enabled=False),
     alarm('a11', 'Renew passport', {"type": "yearly", "time": "09:00", "month": "MARCH", "dayOfMonth": 22, "daysOfMonth": [22], "everyYears": 1, "overflowPolicy": "SKIP"})]
for i in range(39): A.append(alarm(f'm{i}', f'Alarm number {i+1}', D(f'{7+i%12:02d}:{i%60:02d}')))
import base64, urllib.request, urllib.error, zoneinfo
EMU = 'http://127.0.0.1:8098'; ROOT = 'projects/example-firebase-project/databases/(default)/documents'
def b64(o): return base64.urlsafe_b64encode(json.dumps(o).encode()).decode().rstrip('=')
USER = b64({"alg": "none", "typ": "JWT"}) + '.' + b64({"sub": "u1", "user_id": "u1", "iss": "https://securetoken.google.com/example-firebase-project", "aud": "example-firebase-project", "iat": 1, "exp": 4102444800, "firebase": {"sign_in_provider": "google.com"}}) + '.'
def emu(method, path, body=None, auth='owner'):
    r = urllib.request.Request(EMU + path, method=method, data=json.dumps(body).encode() if body is not None else None, headers={'Authorization': 'Bearer ' + auth, 'Content-Type': 'application/json'})
    try:
        with urllib.request.urlopen(r) as x: return x.status, json.loads(x.read() or b'{}')
    except urllib.error.HTTPError as e: return e.code, json.loads(e.read() or b'{}')
def seed(m):
    emu('DELETE', f'/emulator/v1/projects/example-firebase-project/databases/(default)/documents')
    r = [rec(*x) for x in A] + [rec('gone', None)]
    if m == 'bad': r.append(rec('broken', A[0][1]))
    if m == 'edited': r = [rec(*alarm('a1', 'Morning walk moved', D('07:10')))]
    if m == 'empty': r = [rec('gone', None)]
    n = datetime.datetime.now(zoneinfo.ZoneInfo('America/New_York')) + datetime.timedelta(seconds=180 if m == 'soonish' else 90)
    if m in ('soon', 'soonish'): r = [rec(*alarm('s', 'Soon', D(n.strftime('%H:%M')))), rec(*alarm('o', 'Gone after', {'type': 'once', 'date': n.strftime('%Y-%m-%d'), 'time': n.strftime('%H:%M')}))]
    if m == 'three': r = [rec(*alarm('t', 'Three dates', N('09:00', 2, 'SATURDAY'), max=None, end=(datetime.date.today() + datetime.timedelta(days=100)).replace(day=1).isoformat()))]
    if m == 'skipone':
        o = datetime.datetime.fromtimestamp(nextat('12:00'), zoneinfo.ZoneInfo('America/New_York')).strftime('%Y-%m-%d')
        r = [rec(*alarm('f3', 'Dinner', D('19:00'))), rec(*alarm('o1', 'Vet visit', {'type': 'once', 'date': o, 'time': '12:00'})),
             rec(*alarm('p1', 'Pills', D('21:00'), plan={"advanceMode": "EACH_OCCURRENCE", "steps": [{"id": "1", "title": "Blue tablet", "details": None, "repeatCount": 1}, {"id": "2", "title": "Green tablet", "details": None, "repeatCount": 1}]}))]
    if m == 'few': r = [rec(*alarm('f1', 'Morning', D('06:00'))), rec(*alarm('f2', 'Second Saturday', N('09:00', 2, 'SATURDAY'))), rec(*alarm('f3', 'Dinner', D('19:00'))), rec(*alarm('f4', 'Not used', D('05:00'), enabled=False))]
    for i in range(0, len(r), 400): emu('POST', f'/v1/{ROOT}:commit', {"writes": [{"update": x} for x in r[i:i+400]]})
def read(path): return emu('GET', f'/v1/{ROOT}/users/u1/{path}')[1]
def pixel(id, change):
    """What the Pixel would write: a newer revision of one alarm."""
    f = read('alarms/' + id)['fields']; rev = int(f['revision']['integerValue'])
    if change == 'delete': n = rec(id, None, rev + 1)
    elif change == 'break': n = rec(id, f['payload']['stringValue'], rev + 1)
    else:
        p = json.loads(f['payload']['stringValue']); p['alarm']['revision'] = rev + 1; p['alarm'].update({'enabled': True} if change == 'on' else {'label': change}); n = rec(id, json.dumps(p, separators=(',', ':')), rev + 1)
    n['fields']['baseRevision'] = {"integerValue": str(rev)}
    return emu('POST', f'/v1/{ROOT}:commit', {"writes": [{"update": n}]})
def nextat(hhmm):
    z = zoneinfo.ZoneInfo('America/New_York'); n = datetime.datetime.now(z); h, m = map(int, hhmm.split(':'))
    t = n.replace(hour=h, minute=m, second=0, microsecond=0)
    return int((t if t > n else t + datetime.timedelta(days=1)).timestamp())
def ringchange(id, hhmm, kind, minutes='0', when='next'):
    """What the Pixel (0.2.102) writes when it skips or moves one ring: on top of the cloud's version."""
    at = nextat(hhmm) + (86400 if when == 'tomorrow' else 0)
    rev = int(read('alarms/' + id)['fields']['revision']['integerValue'])
    key = f'{id}_{at * 1000}'; old = read('ringChanges/' + key); ver = int(old['fields']['version']['integerValue']) if 'fields' in old else 0
    f = {"schemaVersion": {"integerValue": "1"}, "alarmId": {"stringValue": id}, "scheduledAt": {"integerValue": str(at * 1000)}, "kind": {"stringValue": kind},
         "effectiveAt": {"integerValue": str((at + int(minutes) * 60) * 1000)} if kind == 'move' or (kind == 'skip' and minutes != '0') else {"nullValue": None},
         "alarmRevision": {"integerValue": str(rev)}, "version": {"integerValue": str(ver + 1)}, "baseVersion": {"integerValue": str(ver)} if ver else {"nullValue": None},
         "deviceId": {"stringValue": "pixel"}, "changedAt": {"integerValue": str(int(time.time() * 1000))}}
    w = {"update": {"name": f'{ROOT}/users/u1/ringChanges/{key}', "fields": f}, "updateTransforms": [{"fieldPath": "serverUpdatedAt", "setToServerValue": "REQUEST_TIME"}],
         "currentDocument": {"updateTime": old['updateTime']} if ver else {"exists": False}}
    return emu('POST', f'/v1/{ROOT}:commit', {"writes": [w]}, USER)
def pixelsnooze(id, hhmm, minutes):
    """What the Pixel publishes for the website while it has snoozed one ring: users/{uid}/remote/state."""
    z = zoneinfo.ZoneInfo('America/New_York'); n = datetime.datetime.now(z); h, m = map(int, hhmm.split(':'))
    at = int(n.replace(hour=h, minute=m, second=0, microsecond=0).timestamp()); until = int(time.time()) + int(minutes) * 60
    ring = {"mapValue": {"fields": {"alarmId": {"stringValue": id}, "scheduledAt": {"integerValue": str(at * 1000)}, "effectiveAt": {"integerValue": str(until * 1000 + 437)},
            "state": {"stringValue": "SNOOZED"}, "title": {"stringValue": "Dinner"}}}}
    return emu('PATCH', f'/v1/{ROOT}/users/u1/remote/state', {"fields": {"deviceName": {"stringValue": "Pixel 11 Pro"}, "alarms": {"arrayValue": {"values": [ring]}}, "ringing": {"arrayValue": {}}}})
SEEDS = {'soonish', 'three', 'ok', 'bad', 'edited', 'empty', 'soon', 'few', 'skipone'}
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def out(self, o, s=200):
        b = json.dumps(o).encode(); self.send_response(s); self.send_header('content-type', 'application/json'); self.send_header('content-length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_POST(self):
        n = int(self.headers.get('content-length', 0)); body = self.rfile.read(n).decode(); p = self.path.split('?')[0]; log.append((p, body[:60].split('=')[0]))
        if p == '/google-token': return self.out({"id_token": "g"}) if 'code_verifier=' in body and 'code=fake' in body else self.out({"error": "invalid_grant"}, 400)
        if p == '/idp':
            assert json.loads(body)['autoCreate'] is False
            if mode == 'stranger': return self.out({"error": {"message": "USER_NOT_FOUND"}}, 400)
            return self.out({"localId": "u1", "email": "tester@example.com", "refreshToken": "r1", "idToken": "t1", "expiresIn": "3600"})
        if p == '/refresh':
            if mode == 'revoked': return self.out({"error": {"message": "TOKEN_EXPIRED"}}, 400)
            return self.out({"id_token": "t2", "user_id": "u1", "refresh_token": "r2", "expires_in": "3600"})
        if p.endswith(':commit'):
            if mode == 'down': return self.out({"error": {"message": "The service is unavailable."}}, 503)
            if mode in ('drop', 'blackhole'): return self.close()
            if mode == 'expired' and self.headers['authorization'] != 'Bearer t2': return self.out({"error": {"message": "expired"}}, 401)
            s, o = emu('POST', self.path, json.loads(body), USER)
            log.append(('commit', s, o.get('error', {}).get('status')))
            if mode in ('lost', 'lostblind'): return self.close()
            return self.out(o, s)
        self.out({}, 404)
    def close(self):
        import socket
        self.close_connection = True; self.connection.shutdown(socket.SHUT_RDWR)
    def do_GET(self):
        global mode
        p, _, q = self.path.partition('?')
        if p.startswith('/mode/'):
            mode = p[6:]
            if mode in SEEDS: seed(mode); log.clear()
            return self.out({"mode": mode})
        if p == '/log': return self.out(log)
        if p == '/clearlog': log.clear(); return self.out({})
        if p.startswith('/read/'): return self.out(read(p[6:]))
        if p.startswith('/pixel/'): s, o = pixel(*p[7:].split('/')); return self.out(o, s)
        if p.startswith('/ringchange/'): s, o = ringchange(*p[12:].split('/')); return self.out(o, s)
        if p == '/nextat': return self.out({"at": nextat(q)})
        if p.startswith('/pixelsnooze/'): s, o = pixelsnooze(*p[13:].split('/')); return self.out(o, s)
        if p == '/ringingpixel':
            emu('PATCH', f'/v1/{ROOT}/users/u1/devices/pixel', {"fields": {"deviceId": {"stringValue": "pixel"}, "name": {"stringValue": "Pixel 11 Pro"}, "ringEnabled": {"booleanValue": True}, "active": {"booleanValue": True}, "protocolVersion": {"integerValue": "1"}, "createdAt": {"timestampValue": "2026-01-01T00:00:00Z"}, "lastSeenAt": {"timestampValue": "2026-01-01T00:00:00Z"}}}); return self.out({})
        log.append((p.split('/documents')[-1], q, self.headers.get('authorization')))
        if mode == 'writeonly': return self.out({"error": {"message": "The service is unavailable."}}, 503)
        if mode in ('lostblind', 'blackhole'): return self.close()
        if mode == 'slow': time.sleep(6)
        if mode == 'expired' and self.headers['authorization'] != 'Bearer t2': return self.out({"error": {"message": "expired"}}, 401)
        if mode == 'down': return self.out({"error": {"message": "The service is unavailable."}}, 503)
        if mode == 'halfway' and 'pageToken' in q: return self.out({"error": {"message": "The service is unavailable."}}, 503)
        s, o = emu('GET', p + '?' + q.replace('pageSize=100', 'pageSize=20'), None, USER)
        self.out(o, s)
seed('ok')
http.server.ThreadingHTTPServer(('127.0.0.1', 9137), H).serve_forever()
