package io.github.zonnestralen.vista;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** "Share > NYT Player" from the NYT app or a browser: adds the article to Listen later. */
public class ShareActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = getIntent();
        String text = i.getStringExtra(Intent.EXTRA_TEXT);
        String url = Nyt.findUrl(text);
        if (url == null && i.getData() != null) url = Nyt.findUrl(i.getData().toString());
        if (url == null) {
            Toast.makeText(this, "No NYT link found in what was shared", Toast.LENGTH_LONG).show();
        } else {
            String subject = i.getStringExtra(Intent.EXTRA_SUBJECT);
            if (subject == null && text != null) {
                String rest = text.replace(url, "").trim();
                int nl = rest.indexOf('\n');
                if (nl > 0) rest = rest.substring(0, nl).trim();
                if (rest.length() > 8 && rest.length() < 160 && !rest.startsWith("http")) subject = rest;
            }
            Nyt nyt = Nyt.get(this);
            nyt.add(url, subject);
            nyt.log("Shared: " + (subject != null ? subject : Nyt.titleFromUrl(url)) + "  " + url);
            final String u = url;
            new Thread(() -> { nyt.findAudio(u); nyt.measure(u); }).start(); // check right away, so the log shows if it has audio
            Toast.makeText(this, "NYT Player: added to Listen later", Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
