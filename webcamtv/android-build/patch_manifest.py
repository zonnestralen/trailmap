"""Adds the permissions and the Cast options to the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
m = m.replace('</application>', '''    <meta-data android:name="com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME" android:value="io.github.zonnestralen.webcamtv.TvOptions" />
    </application>''', 1)
m = m.replace('</manifest>', '''    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
    <uses-feature android:name="android.hardware.location.gps" android:required="false" />
</manifest>''', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
