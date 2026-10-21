import os, sys, json, base64, time
sys.path.insert(0, ".")
from jwgl_uniapp import get_id_token, get_month_schedule, new_session
acc, pwd = os.environ["SDJU_USER"], os.environ["SDJU_PASS"]
s, tok, cas = get_id_token(acc, pwd)
p = tok.split(".")[1]
p += "=" * (-len(p) % 4)
payload = json.loads(base64.urlsafe_b64decode(p))
print("idToken payload:", payload["iss"], payload["username"], "ttl:", payload["exp"] - int(time.time()))
st1, d1 = get_month_schedule(s, tok, "")
st2, d2 = get_month_schedule(s, tok, "2026-10")
print("no-param:", st1, "days:", len(d1), "| with date:", st2, "days:", len(d2), "| same:", d1 == d2)
# sanity: count teaching events for fall term
ev = [c for v in d2.values() for c in (v or []) if c.get("context") and c.get("startTime")]
print("teaching events total:", len(ev))
