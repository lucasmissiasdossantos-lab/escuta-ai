"""Coloca a bolinha flutuante no projeto Android gerado pelo Capacitor."""
import re, shutil, pathlib

root = pathlib.Path('android/app/src/main')
java = root / 'java/com/escutaai/app'
for f in ['MainActivity.java', 'BubblePlugin.java', 'BubbleService.java', 'BubbleView.java']:
    shutil.copy(pathlib.Path('native') / f, java / f)

m = root / 'AndroidManifest.xml'
xml = m.read_text(encoding='utf-8')
perms = [
    'android.permission.RECORD_AUDIO',
    'android.permission.MODIFY_AUDIO_SETTINGS',
    'android.permission.SYSTEM_ALERT_WINDOW',
    'android.permission.FOREGROUND_SERVICE',
    'android.permission.FOREGROUND_SERVICE_MICROPHONE',
    'android.permission.POST_NOTIFICATIONS',
]
add = ''.join(f'    <uses-permission android:name="{p}" />\n' for p in perms if p not in xml)
xml = xml.replace('</manifest>', add + '</manifest>')
service = ('        <service android:name=".BubbleService" android:exported="false" '
           'android:foregroundServiceType="microphone" />\n    </application>')
if 'BubbleService' not in xml:
    xml = xml.replace('    </application>', service, 1)
m.write_text(xml, encoding='utf-8')
print(xml)
