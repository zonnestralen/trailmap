"""Adds the Android Auto parts to an app's generated AndroidManifest: patch_manifest.py MANIFEST SERVICE LABEL"""
import sys
p, service, label = sys.argv[1:4]
m = open(p).read()
parts = f'''        <meta-data android:name="com.google.android.gms.car.application" android:resource="@xml/automotive_app_desc" />
        <service android:name="{service}" android:exported="true" android:label="{label}">
            <intent-filter>
                <action android:name="android.media.browse.MediaBrowserService" />
            </intent-filter>
        </service>
        <provider android:name="io.github.zonnestralen.car.CarPics" android:authorities="${{applicationId}}.car" android:exported="true" />
'''
m = m.replace('</application>', parts + '    </application>', 1)
m = m.replace('</manifest>', '    <queries><intent><action android:name="android.intent.action.TTS_SERVICE" /></intent></queries>\n</manifest>', 1)
open(p, 'w').write(m)
