"""Ad-skip experiment, run on GitHub: downloads Pivot episodes several times and tests the app's ad detection on them."""
import json, os, re, subprocess, sys, time, urllib.parse, urllib.request, xml.etree.ElementTree as ET

START = time.time()
OUT = "results"
os.makedirs(OUT, exist_ok=True)
UAS = {
    "d": "Overcast/3.0 (+http://overcast.fm/; iOS podcast app)",
    "e": "Spotify/8.9.0 Android/34 (SM-S918B)",
    "a": "PodcastPlayer/7 (Android)",
    "b": "AppleCoreMedia/1.0.0.21E236 (iPhone; U; CPU OS 17_4 like Mac OS X; en_us)",
    "c": "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36",
}

def get(url, ua=UAS["a"]):
    r = urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": ua}), timeout=60)
    return r.read(), r.geturl()

def lookup(term):
    d = json.loads(get("https://itunes.apple.com/search?media=podcast&limit=8&term=" + urllib.parse.quote(term))[0])
    for x in d["results"]:
        print("SEARCH", term, "|", x.get("collectionName"), "|", x.get("artistName"), "|", x.get("collectionId"), "|", x.get("feedUrl"))
    return d["results"]

for t in ["Atlantic Audio Articles", "The Atlantic Audio", "Atlantic narrated articles", "The Atlantic&attribute=artistTerm"]:
    try: lookup(t) if "&" not in t else [print("ARTIST", x.get("collectionName"), "|", x.get("collectionId"), "|", x.get("feedUrl"))
                                          for x in json.loads(get("https://itunes.apple.com/search?media=podcast&limit=60&term=" + t)[0])["results"]]
    except Exception as e: print("search failed", t, e)
try:
    page = get("https://podcasts.apple.com/us/channel/the-atlantic/id6445622590", UAS["c"])[0].decode("utf-8", "replace")
    for m in sorted(set(re.findall(r'podcasts\.apple\.com/[a-z]{2}/podcast/([a-z0-9-]+)/id(\d+)', page))): print("CHANNEL", m)
except Exception as e: print("channel failed", e)
for g in ["atlanticaudioarticles", "theatlanticaudioarticles", "audioarticles", "atlantic-audio-articles"]:
    try: print("GUESS", g, ET.fromstring(get("https://feeds.megaphone.fm/" + g)[0]).findtext("./channel/title"))
    except Exception as e: print("GUESS", g, "no", e)

feed = json.loads(get("https://itunes.apple.com/lookup?entity=podcast&id=1073226719")[0])["results"][0]["feedUrl"]
print("PIVOT FEED", feed)
root = ET.fromstring(get(feed)[0])
items = root.findall("./channel/item")[1:4]
subprocess.run(["javac", "-d", "cls", "../app/src/main/java/io/github/zonnestralen/podcast/AdDiff.java",
                "../app/src/main/java/io/github/zonnestralen/podcast/AdWords.java"], check=True)

def java(cls, *args):
    return subprocess.run(["java", "-cp", "cls", "io.github.zonnestralen.podcast." + cls, *args], capture_output=True, text=True).stdout

for n, it in enumerate(items):
    url = it.find("enclosure").get("url")
    print("\n===== EPISODE", n, it.findtext("title"), it.findtext("pubDate"))
    for k, ua in sorted(UAS.items()):
        t = time.time()
        data, final = get(url, ua)
        open(f"{OUT}/e{n}{k}.mp3", "wb").write(data)
        print("copy", k, len(data), "bytes", round(time.time() - t), "s via", urllib.parse.urlparse(final).netloc)
        time.sleep(3)
    for o in "bcde":
        print(f"--- a vs {o}")
        print(java("AdDiff", f"{OUT}/e{n}a.mp3", f"{OUT}/e{n}{o}.mp3"))

# Method 3 on the first episode (and the second if time allows)
if not os.path.isdir("model"):
    subprocess.run("curl -sL -o m.zip https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip && unzip -q m.zip && mv vosk-model-small-en-us-0.15 model", shell=True, check=True)
from vosk import Model, KaldiRecognizer
model = Model("model")
for n in range(len(items)):
    if time.time() - START > 2400: break
    t = time.time()
    rec = KaldiRecognizer(model, 16000)
    rec.SetWords(True)
    p = subprocess.Popen(["ffmpeg", "-loglevel", "quiet", "-i", f"{OUT}/e{n}a.mp3", "-ar", "16000", "-ac", "1", "-f", "s16le", "-"], stdout=subprocess.PIPE)
    with open(f"{OUT}/e{n}a.words.jsonl", "w") as w:
        while True:
            d = p.stdout.read(8000)
            if not d: break
            if rec.AcceptWaveform(d): w.write(rec.Result().replace("\n", " ") + "\n")
        w.write(rec.FinalResult().replace("\n", " ") + "\n")
    print(f"\n===== TRANSCRIPT {n} took {round(time.time() - t)} s")
    print(java("AdWords", f"{OUT}/e{n}a.words.jsonl"))
    # what is said at the start of each part that differs between copies
    words = []
    for line in open(f"{OUT}/e{n}a.words.jsonl"):
        words += json.loads(line).get("result", [])
    for o in "bcde":
        for line in java("AdDiff", f"{OUT}/e{n}a.mp3", f"{OUT}/e{n}{o}.mp3").splitlines():
            m = re.match(r"ONLY_A (\d+) (\d+)", line)
            if m:
                s, e = int(m.group(1)) / 1000, int(m.group(2)) / 1000
                said = " ".join(x["word"] for x in words if s - 2 <= x["start"] < s + 10)
                tail = " ".join(x["word"] for x in words if e - 6 <= x["start"] < e + 6)
                print(f"DIFF vs {o} {round(s)}-{round(e)} s: {said} ... {tail}")
for f in os.listdir(OUT):
    if f.endswith(".mp3"): os.remove(f"{OUT}/{f}")
