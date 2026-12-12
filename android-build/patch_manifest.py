"""Adds permissions and 'open/share GPX with TrailMap' intent filters to the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
perms = ['ACCESS_COARSE_LOCATION', 'ACCESS_FINE_LOCATION', 'FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_LOCATION',
         'POST_NOTIFICATIONS', 'MANAGE_EXTERNAL_STORAGE', 'READ_EXTERNAL_STORAGE']
add = ''.join(f'    <uses-permission android:name="android.permission.{x}" />\n' for x in perms if f'permission.{x}"' not in m)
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
open(p, 'w').write(m)
print(m)
