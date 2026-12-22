"""Writes sample lists into the debug app's preferences, for the emulator screenshots (test data only)."""
import json, sys, time, os
from xml.sax.saxutils import escape

def jhash(s):  # Java String.hashCode, as Integer.toHexString
    h = 0
    for ch in s:
        h = (31 * h + ord(ch)) & 0xFFFFFFFF
    return format(h, 'x')

now = int(time.time() * 1000)
day = 86_400_000
AUDIO = "https://raw.githubusercontent.com/anars/blank-audio/master/15-seconds-of-silence.mp3"
IMG = "https://raw.githubusercontent.com/opencv/opencv/4.x/samples/data/"
PICS = ["building.jpg", "aero1.jpg", "home.jpg", "orange.jpg", "fruits.jpg", "butterfly.jpg", "starry_night.jpg", "baboon.jpg"]
AUTHORS = ["Cade Sample", "Test Author", "Jane Example and Sam Placeholder", "Test Author"]
def art(slug, sec="technology"):
    return f"https://www.nytimes.com/2026/12/21/{sec}/{slug}.html"

top = [("Test article: how chip makers plan for the next AI boom", art("test-chips"), 0),
       ("Test article: Europe's winter energy question", art("test-energy", "world"), 0),
       ("Test article: what a long walk does to your brain", art("test-walk", "well"), 1),
       ("Test article: the economics of a four-day week", art("test-week", "business"), 3)]
topic_ai = [("Test article: a chatbot that reads your mail", art("test-mail")),
            ("Test article: robots in the warehouse, a year on", art("test-robots"))]
topic_mag = [("Test article: the woman who maps the ocean floor", art("test-ocean", "magazine")),
             ("Test article: inside a very long kitchen", art("test-kitchen", "magazine"))]
topic_world = [("Test article: Dutch dikes and the next storm", art("test-dikes", "world/europe"))]
saved = [("Test article: the long read about rivers", art("test-rivers", "magazine")),
         ("Test article: Krugman on inflation (sample)", art("test-inflation", "opinion"))]

def s(name, v): return f'    <string name="{name}">{escape(v, {chr(34): "&quot;"})}</string>\n'
def l(name, v): return f'    <long name="{name}" value="{v}" />\n'
def b(name, v): return f'    <boolean name="{name}" value="{str(v).lower()}" />\n'
def xml(body): return "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + body + "</map>\n"

nyt = s("top5", json.dumps([{"t": t, "u": u, "a": AUDIO} for t, u, _ in top]))
nyt += l("top5Time", now - 3600_000)
nyt += s("topic_ai", json.dumps([{"t": t, "u": u, "a": AUDIO} for t, u in topic_ai]))
nyt += l("topicTime_ai", now - 7200_000)
nyt += s("topic_magazine", json.dumps([{"t": t, "u": u, "a": AUDIO} for t, u in topic_mag]))
nyt += l("topicTime_magazine", now - 7200_000)
nyt += s("topic_world", json.dumps([{"t": t, "u": u, "a": AUDIO} for t, u in topic_world]))
nyt += l("topicTime_world", now - 7200_000)
nyt += s("saved", json.dumps([{"t": t, "u": u} for t, u in saved]))

prog = ""
for i, (t, u, ago) in enumerate(top):
    k = jhash(u)
    prog += l("pub" + k, now - ago * day) + l("d" + k, (9 + 4 * i) * 60_000)
    prog += s("img" + k, IMG + PICS[i])
    prog += s("about" + k, json.dumps({"by": AUTHORS[i], "s": "A sample summary for the screenshot test, two lines at most, so the list shows how a real summary reads."}))
for i, (t, u) in enumerate(topic_ai + saved[:1]):
    k = jhash(u)
    prog += s("img" + k, IMG + PICS[4 + i]) + l("d" + k, (14 + 6 * i) * 60_000)
    prog += s("about" + k, json.dumps({"by": "Test Author", "s": "Another sample summary, used on the full player and in the lists."}))
for i, (t, u) in enumerate(topic_mag + topic_world):
    k = jhash(u)
    prog += s("img" + k, IMG + PICS[(i + 6) % len(PICS)]) + l("d" + k, (11 + 5 * i) * 60_000) + l("pub" + k, now - i * day)
k = jhash(top[1][1]); prog += l("p" + k, 4 * 60_000)
k = jhash(top[2][1]); prog += b("h" + k, True)
k = jhash(saved[0][1]); prog += l("d" + k, 22 * 60_000) + l("p" + k, 15 * 60_000)
prog += s("lastUrl", saved[0][1]) + s("lastTitle", saved[0][0]) + s("lastList", "saved")
prog += s("history", json.dumps([{"t": top[2][0], "u": top[2][1], "w": now - 3600_000, "h": True},
                                 {"t": saved[0][0], "u": saved[0][1], "w": now - day - 3600_000, "h": False}]))
out = sys.argv[1]
os.makedirs(out, exist_ok=True)
open(os.path.join(out, "nyt.xml"), "w").write(xml(nyt))
open(os.path.join(out, "progress.xml"), "w").write(xml(prog))
