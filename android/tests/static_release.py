"""Static inspection, no device, API key or network required."""
import sys, zipfile, re
from pathlib import Path
root=Path(__file__).resolve().parents[1]
src=root/'src/com/agentoffice/app'
html=(root/'assets/office.html').read_text('utf8')
office=(src/'OfficeService.java').read_text('utf8')
photo=(src/'PhotoStore.java').read_text('utf8')
main=(src/'MainActivity.java').read_text('utf8')
def check(name,condition):
    if not condition: raise ValueError(name)
    print('OK',name)
with zipfile.ZipFile(sys.argv[1]) as apk:
    check('APK CRC',apk.testzip() is None)
    check('embedded HTML',apk.read('assets/office.html')==(root/'assets/office.html').read_bytes())
    check('no signing containers',not any(x.endswith(('.keystore','.jks','.p12','.pem','.dat')) for x in apk.namelist()))
check('storage key and origin',"office-app-v1-state" in html and 'https://office.invalid/' in main)
check('minimal photo index','id TEXT PRIMARY KEY,path TEXT NOT NULL,bytes INTEGER,w INTEGER,h INTEGER' in photo and 'BLOB' not in photo)
check('private storage','context.getFilesDir()' in photo and 'openInputStream(uri)' in photo)
check('photo limits','20*1024*1024' in photo and '40000000' in photo and 'out.size()<=limit' in photo)
check('photo transport','"image_url"' in office and 'data:image/jpeg;base64,' in office and 'data:image/jpeg;base64,' not in html)
check('vision gate','"yes".equals(read(req,"vision"))' in office and "vision:seatById(id).vision||'unknown'" in html)
check('model host safety',office.count('setInstanceFollowRedirects(false)')>=2 and 'https://"+host+"/v1/' in office)
check('photo error isolation','reply.skipped=true' in html and 'if(!topic.messages[r.start]?.attachment)break' in html)
check('text-only worker','map(({role,text,seatId})=>({role,text,seatId}))' in html)
check('masked key storage',"['key','model','url'].includes(k)?undefined:v" in html)
check('balance refresh','refreshAll' in html and 'balanceEndpoint' in office and '未知' in office)
if len(sys.argv)>2:
    with zipfile.ZipFile(sys.argv[2]) as old:
        for name in ('SecureConfigStore.java','ConfigStore.java','UpdateService.java','UpdateManager.java','UpdateApkProvider.java'):
            p=src/name
            check(name,old.read('android/'+p.relative_to(root).as_posix())==p.read_bytes())
        baseline=old.read('android/assets/office.html').decode().replace('\r\n','\n')
        for start,end in [('var DEFAULT_SEATS','function myMsg'),('function makePlan','function participantUI'),('function taskFor','function limitReply'),("els.messageInput.addEventListener('keydown'","els.sendBtn.addEventListener"),('var menu = null, toast','</script>'),('function initUpdate','function bindEvents'),('function apply(mode)','</script>')]:
            def block(s):
                i=s.index(start)
                return s[i:s.index(end,i)]
            check(start,block(baseline)==block(html))
        check('manifest except version',old.read('android/AndroidManifest.xml').decode().replace('\r\n','\n').replace('versionCode="5"','versionCode="6"').replace('1.2.0','1.3.0')==(root/'AndroidManifest.xml').read_text('utf8'))


