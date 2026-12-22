"""Run after system.py on the disposable Compose stack."""
import os
import time
import requests
from selenium import webdriver
from selenium.webdriver.common.by import By
from selenium.webdriver.support.ui import Select, WebDriverWait

options=webdriver.ChromeOptions()
options.add_argument("--headless=new")
options.add_argument("--window-size=1440,1250")
with webdriver.Chrome(options=options) as browser:
    browser.get("http://127.0.0.1:18080/")
    browser.find_element(By.NAME,"username").send_keys("operator")
    browser.find_element(By.NAME,"password").send_keys(os.environ["OPERATOR_PASSWORD"])
    browser.find_element(By.CSS_SELECTOR,"button").click()
    wait=WebDriverWait(browser,25)
    def element(name):
        return browser.find_element(By.ID,name)
    wait.until(lambda _: element("send").is_enabled())
    Select(element("mode")).select_by_value("flaky")
    element("send").click()
    wait.until(lambda _: "Accepted event" in element("notice").text)
    event=element("notice").text.split()[-1]
    wait.until(lambda _: event in element("route").text and "HTTP 204" in element("history").text)
    assert element("history").text.count("HTTP 503")==2
    browser.save_screenshot("console.png")

query="sum(relay_delivery_seconds_count)"
for _ in range(15):
    data=requests.get("http://localhost:19090/api/v1/query",params={"query":query},timeout=5).json()
    if data["data"]["result"] and float(data["data"]["result"][0]["value"][1])>0:
        break
    time.sleep(2)
else:
    raise AssertionError("Missing worker metrics")
dashboard=requests.get("http://localhost:13000/api/dashboards/uid/eventrelay",
    auth=("admin",os.environ["OPERATOR_PASSWORD"]),timeout=10)
assert len(dashboard.json()["dashboard"]["panels"])==4
print("Chrome scenario, Prometheus scrape and Grafana provisioning verified")
