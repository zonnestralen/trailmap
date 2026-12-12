"""Adds Bluetooth permissions to the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
add = '''    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" android:maxSdkVersion="30" />
    <uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />
    <uses-permission android:name="android.permission.BLUETOOTH_ADMIN" android:maxSdkVersion="30" />
    <uses-permission android:name="android.permission.BLUETOOTH_SCAN" android:usesPermissionFlags="neverForLocation" tools:targetApi="s" />
    <uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
    <uses-feature android:name="android.hardware.bluetooth_le" android:required="false" />
'''
if 'xmlns:tools=' not in m:
    m = m.replace('<manifest ', '<manifest xmlns:tools="http://schemas.android.com/tools" ', 1)
m = m.replace('</manifest>', add + '</manifest>')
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
