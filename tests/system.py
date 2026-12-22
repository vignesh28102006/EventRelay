"""Run only against a fresh, disposable EventRelay Compose project."""
import concurrent.futures
import json
import os
import re
import subprocess
import time
import uuid
import requests

assert os.environ.get("DISPOSABLE_STACK") == "yes"
url = "http://127.0.0.1:18080"
session = requests.Session()
login = session.get(url+"/login", timeout=10)
csrf = re.search('name="_csrf"[^>]+value="([^"]+)"',login.text)[1]
session.post(url+"/login",data={"username":"operator","password":os.environ["OPERATOR_PASSWORD"],
                             "_csrf":csrf},timeout=10)
def get(path):
    r = session.get(url+"/api/"+path,timeout=10)
    r.raise_for_status()
    return r.json()

overview = get("overview")
assert overview["events"] == 0
session.headers["X-CSRF-TOKEN"] = overview["token"]

def post(path,data):
    r=session.post(url+"/api/"+path,json=data,timeout=20)
    r.raise_for_status()
    return r.json() if r.content else None

def publish(mode="ok",topic="invoice.issued"):
    event={"id":str(uuid.uuid4()),"topic":topic,"payload":{"simulation":mode}}
    assert post("events",event)["accepted"]
    return event

def wait(check,limit=75):
    start=time.monotonic()
    while time.monotonic()-start<limit:
        result=check()
        if result:
            return result
        time.sleep(.15)
    raise AssertionError(str(get("overview"))[:1200])

def jobs(event,state,n=1):
    def done():
        rows=get("events/"+event["id"])
        return rows if len(rows)==n and all(row["state"]==state for row in rows) else None
    return wait(done)

def receipts():
    return requests.get("http://127.0.0.1:18081",timeout=5).json()

def compose(*args):
    subprocess.run(["docker","compose",*args],check=True,timeout=45)

first=publish("flaky","invoice.paid")
assert post("events",first)["accepted"] is False
assert session.post(url+"/api/events",json={**first,"payload":{}},timeout=5).status_code == 409
for job in jobs(first,"SENT",2):
    assert job["attempts"]==3
    assert [h["outcome"] for h in get("deliveries/"+job["id"])]==["HTTP_503","HTTP_503","HTTP_204"]
outage=publish("outage")
dead=jobs(outage,"DEAD")[0]
assert dead["attempts"]==5
post("deliveries/"+dead["id"]+"/replay",{})
assert jobs(outage,"SENT")[0]["replays"]==1
print("Routing, idempotency, retry and replay passed",flush=True)

# Hold the HTTP response after recording a side effect. Interrupt its worker.
compose("stop","worker2")
before=receipts()
slow=publish("slow")
wait(lambda:receipts()["unique"]==before["unique"]+1)
compose("kill","worker1")
start=time.monotonic()
compose("start","worker2")
recovered=jobs(slow,"SENT")[0]
seconds=round(time.monotonic()-start,2)
trace=get("deliveries/"+recovered["id"])
assert "LEASE_RECOVERED" in [h["outcome"] for h in trace],trace
assert receipts()=={"unique":before["unique"]+1,"duplicates":before["duplicates"]+1}
compose("start","worker1")
time.sleep(18)
print("Crash after receipt recovered",seconds,flush=True)

# Eight independent clients share the authenticated operator session.
from threading import local
clients=local()
def submit(i):
    if not hasattr(clients,"s"):
        clients.s=requests.Session()
        clients.s.cookies.update(session.cookies)
        clients.s.headers.update(session.headers)
    data={"id":str(uuid.uuid4()),"topic":"invoice.paid","payload":{"number":i}}
    then=time.monotonic()
    response=clients.s.post(url+"/api/events",json=data,timeout=25)
    assert response.json()["accepted"]
    return (time.monotonic()-then)*1000

size=1000
baseline=receipts()
started=time.monotonic()
with concurrent.futures.ThreadPoolExecutor(8) as pool:
    times=sorted(pool.map(submit,range(size)))
ingest=time.monotonic()-started

def complete():
    stats=get("overview")
    counts={item["state"]:item["total"] for item in stats["counts"]}
    return counts.get("SENT",0)==size*2+4 and stats["pending"]==0

wait(complete,150)
elapsed=time.monotonic()-started
assert receipts()["unique"]-baseline["unique"]==size*2
result={"events":size,"deliveries":size*2,"clients":8,
        "publish_p95_ms":round(times[949],2),"publish_per_second":round(size/ingest,2),
        "batch_seconds":round(elapsed,2),"deliveries_per_second":round(size*2/elapsed,2),
        "batch_duplicate_receipts":receipts()["duplicates"]-baseline["duplicates"],
        "recovery_seconds_including_worker_start":seconds,"recovery_trace":trace}
print(json.dumps(result,indent=2))
with open("results.json","w") as f:
    json.dump(result,f,indent=2)
