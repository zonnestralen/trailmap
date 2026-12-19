"""Ad-skip experiment, run on GitHub: tries the app's ad detection on real episodes. Round 3: transcripts in the log."""
import json, os, subprocess, sys, time, urllib.request, xml.etree.ElementTree as ET

OUT = "results"
os.makedirs(OUT, exist_ok=True)

def get(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "PodcastPlayer/7 (Android)"}), timeout=60).read()

subprocess.run(["javac", "-d", "cls", "../app/src/main/java/io/github/zonnestralen/podcast/AdDiff.java",
                "../app/src/main/java/io/github/zonnestralen/podcast/AdWords.java"], check=True)

atl = ET.fromstring(get("https://feeds.megaphone.fm/audioarticles"))
print("ATLANTIC", atl.findtext("./channel/title"), len(atl.findall("./channel/item")), "items")
for it in atl.findall("./channel/item")[:5]:
    print("ATL ITEM", it.findtext("title"), "|", it.findtext("pubDate"), "|", it.findtext("{http://www.itunes.com/dtds/podcast-1.0.dtd}duration"))

pivot = ET.fromstring(get("https://feeds.megaphone.fm/pivot")).findall("./channel/item")[1:4]
eps = [("pivot%d" % n, it.find("enclosure").get("url")) for n, it in enumerate(pivot)]
eps.append(("atlantic", atl.findall("./channel/item")[0].find("enclosure").get("url")))
if not os.path.isdir("model"):
    subprocess.run("curl -sL -o m.zip https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip && unzip -q m.zip && mv vosk-model-small-en-us-0.15 model", shell=True, check=True)
from vosk import Model, KaldiRecognizer
model = Model("model")
for name, url in eps:
    open(f"{OUT}/{name}.mp3", "wb").write(get(url))
    rec = KaldiRecognizer(model, 16000)
    rec.SetWords(True)
    p = subprocess.Popen(["ffmpeg", "-loglevel", "quiet", "-i", f"{OUT}/{name}.mp3", "-ar", "16000", "-ac", "1", "-f", "s16le", "-"], stdout=subprocess.PIPE)
    with open(f"{OUT}/{name}.jsonl", "w") as w:
        while True:
            d = p.stdout.read(8000)
            if not d: break
            if rec.AcceptWaveform(d): w.write(rec.Result().replace("\n", " ") + "\n")
        w.write(rec.FinalResult().replace("\n", " ") + "\n")
    os.remove(f"{OUT}/{name}.mp3")
    print(f"\n===== {name}")
    print(subprocess.run(["java", "-cp", "cls", "io.github.zonnestralen.podcast.AdWords", f"{OUT}/{name}.jsonl"], capture_output=True, text=True).stdout)
    for line in open(f"{OUT}/{name}.jsonl"):
        r = json.loads(line).get("result", [])
        if r: print("W", name, " ".join("%d:%s" % (x["start"] * 10, x["word"]) for x in r))
