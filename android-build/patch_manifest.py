"""Adds permissions and 'open/share GPX with TrailMap' intent filters to the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
# Without ACCESS_NETWORK_STATE the web page always believes it is online and never hears that the connection is back.
perms = ['ACCESS_NETWORK_STATE', 'ACCESS_COARSE_LOCATION', 'ACCESS_FINE_LOCATION', 'FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_LOCATION',
         'POST_NOTIFICATIONS']
add = ''.join(f'    <uses-permission android:name="android.permission.{x}" />\n' for x in perms if f'permission.{x}"' not in m)
add += '''    <uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />
    <uses-permission android:name="android.permission.BLUETOOTH_ADMIN" android:maxSdkVersion="30" />
    <uses-permission android:name="android.permission.BLUETOOTH_SCAN" android:usesPermissionFlags="neverForLocation" tools:targetApi="s" />
    <uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
    <uses-feature android:name="android.hardware.bluetooth_le" android:required="false" />
'''
if 'xmlns:tools=' not in m:
    m = m.replace('<manifest ', '<manifest xmlns:tools="http://schemas.android.com/tools" ', 1)
m = m.replace('</manifest>', add + '</manifest>')
mimes = ['application/gpx+xml', 'application/gpx', 'application/octet-stream', 'application/xml', 'text/xml']
data = ''.join(f'                <data android:mimeType="{x}" />\n' for x in mimes)
filters = f'''
            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <action android:name="android.intent.action.SEND_MULTIPLE" />
                <category android:name="android.intent.category.DEFAULT" />
{data}            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.BROWSABLE" />
                <data android:scheme="content" />
                <data android:scheme="file" />
{data}            </intent-filter>
'''
i = m.index('</activity>')
m = m[:i] + filters + '        ' + m[i:]
m = m.replace('</application>', '''        <service android:name=".HrService" android:exported="false" android:foregroundServiceType="connectedDevice" />
''' + '    </application>', 1)
for x in '''    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.VIBRATE" />
'''.splitlines():
    if x.split('"')[1] not in m: m = m.replace('</manifest>', x + '\n</manifest>')
open(p, 'w').write(m)
print(m)
