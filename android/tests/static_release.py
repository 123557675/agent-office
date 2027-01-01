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
check('balance card manual refresh','id="balanceCard"' in html and 'id="quota-deepseek"' in html and 'id="quota-doubao"' in html and 'data-quota-refresh="deepseek"' in html and 'data-quota-refresh="doubao"' in html and "quotaList.addEventListener('click'" in html)
check('deepseek official balance','https://api.deepseek.com/user/balance' in office and 'setRequestProperty("Authorization", "Bearer " + key)' in office.split('private static JSONObject deepseekBalance',1)[1].split('private static JSONObject legacyBalance',1)[0] and 'balance_infos' in office and 'total_balance' in office and "out.append(currency).append(' ').append(n.toPlainString())" in office)
check('deepseek official host only','deepseekBase(base)' in office and '"api.deepseek.com".equalsIgnoreCase(host)' in office and '自定义地址不查官方余额' in office)
check('doubao no API-key balance stays unknown','"doubao".equals(id)' in office and '官方无 API Key 余额接口' in office and '/api/v3/usage' not in office and 'volcengineapi.com/?Action' not in office)
check('balance failure fallback',"text='余额 未知'" in html and "catch{text='余额 未知';}" in html and "raw||'未知'" in html)
check('version 1.4.1','versionName="1.4.1"' in (root/'AndroidManifest.xml').read_text('utf8') and 'versionCode="9"' in (root/'AndroidManifest.xml').read_text('utf8') and 'v1.4.1' in html and 'VERSION_NAME = "1.4.1"' in (src/'AppVersion.java').read_text('utf8') and 'VERSION_CODE = 9' in (src/'AppVersion.java').read_text('utf8'))
check('topic draft per topic',"draft: typeof t.draft === 'string' ? t.draft : ''" in html and 'function scheduleTopicDraftSave' in html and 'draftSaveTimer=setTimeout(function(){draftSaveTimer=0;saveState();},300)' in html and 'clearTopicDraft(topic);' in html and html.index('clearTopicDraft(topic);') < html.index('saveState();',html.index('clearTopicDraft(topic);')))
check('draft flush lifecycle','function bindDraftLifecycle' in html and "'visibilitychange'" in html and "'pagehide'" in html and "'beforeunload'" in html and "window.addEventListener('blur',flushTopicDraft)" in html and 'window.__officeFlushDraft' in html and 'window.__officeFlushDraft' in main and 'protected void onPause()' in main and 'flushDraftToStorage();' in main)
check('photo draft not persisted','function leaveActiveTopicForSwitch' in html and "drafts.set(topicId,{id:p.id,label:p.label||'[图片]',w:p.w,h:p.h})" in html and '已切换话题，未发送图片已移除，请重新选择' in html and "native('removePhoto','',{photoId:draft.id})" in html)
check('draft not in notebook',"const noteInfo=" in html and 'draft' not in html[html.index("const noteInfo="):html.index('function scheduleNotes')] and 'draft' not in html[html.index('function contextFor'):html.index('function renderNotebook')])
check('scroll follow by gesture, no pixel threshold','function isAtLatest()' in html and 'l.scrollTop >= l.scrollHeight - l.clientHeight' in html and 'function finishScrollGesture()' in html and 'setFollowLatest(isAtLatest())' in html and not re.search(r'scrollHeight\s*-\s*\d+',html) and not re.search(r'clientHeight\s*[<>]=?\s*\d',html) and 'overflow-anchor: none' in html and 'new ResizeObserver' in html and 'function markUnseenIfAway' in html and 'id="newMsgBar"' in html and '回到底部' in html and '有新消息' in html)
check('image aspect placeholder','function photoDims' in html and 'aspect-ratio:' in html and 'msg.photoW' in html and 'photo.photoW=draft.w' in html and '.put("w",w).put("h",h)' in photo)
check('code block limited height scroll',re.search(r'\.snippet pre\s*\{[^}]*max-height:\s*240px',html,re.S) is not None and re.search(r'\.snippet pre\s*\{[^}]*overflow-y:\s*auto',html,re.S) is not None and 'overscroll-behavior: contain' in html)
check('readonly status strip','id="runStrip"' in html and 'id="stripToggle"' in html and 'aria-expanded' in html and 'function renderStatusStrip' in html and all(('data-strip-row="'+r+'"') in html for r in ('participants','host','lead','progress','failures','statuses')) and 'function jumpFromStrip' in html and 'ui.stripOpen = !ui.stripOpen;' in html and '阵容已修改，下一轮生效' in html)
check('seat status enum',all(x in html for x in ('未配Key','余额不可用','超时失败','特邀不参会','已配未参会')) and 'data-seat-status' in html and 'function seatStatus' in html)
check('eligible host lead plan','function eligible' in html and 'if(balanceUnavailable(s.id))return false;' in html and 'return !isInviteOnly(s)||!!s.guest;' in html and "if(s.id==='nono')return true;" in html and 'function makePlan' in html and 'function ensureHost' in html and "if(s.id==='nono'||isInviteOnly(s))continue;" in html and 'if(!seat.guest)ensureHost();' in html and '诺诺（非本人）' in html)
check('mid-round lineup snapshot','invited:plan.filter(id=>isInviteOnly(seatById(id)))' in html and 'isInviteOnly(seatById(id))&&!(r.invited||[]).includes(id)' in html and 'if(!Array.isArray(topic.run.invited))topic.run.invited=topic.run.plan.filter(id=>isInviteOnly(seatById(id)))' in html)
check('balance unavailable signal','payload.has("is_available") && !payload.optBoolean("is_available", true)' in office and 'result.put("available", false)' in office and 'data.available===false' in html and 'function balanceUnavailableFrom' in html)
if len(sys.argv)>2:
    with zipfile.ZipFile(sys.argv[2]) as old:
        for name in ('SecureConfigStore.java','ConfigStore.java','UpdateService.java','UpdateManager.java','UpdateApkProvider.java'):
            p=src/name
            check(name,old.read('android/'+p.relative_to(root).as_posix())==p.read_bytes())
        baseline=old.read('android/assets/office.html').decode().replace('\r\n','\n')
        for start,end in [('var DEFAULT_SEATS','function myMsg'),('function taskFor','function limitReply'),("els.messageInput.addEventListener('keydown'","els.sendBtn.addEventListener"),('function bubbleText','function hideMenu'),('function makePlan','function samePlan'),('function stageOf','function participantUI'),('function initUpdate','function bindEvents'),('function apply(mode)','</script>')]:
            def block(s):
                i=s.index(start)
                return s[i:s.index(end,i)]
            check(start,block(baseline)==block(html))
        old_man=old.read('android/AndroidManifest.xml').decode().replace('\r\n','\n')
        cur_man=(root/'AndroidManifest.xml').read_text('utf8')
        old_code=re.search(r'android:versionCode="(\d+)"',old_man).group(1)
        old_name=re.search(r'android:versionName="([^"]+)"',old_man).group(1)
        expected=old_man.replace('android:versionCode="%s"'%old_code,'android:versionCode="%s"'%re.search(r'android:versionCode="(\d+)"',cur_man).group(1)).replace('android:versionName="%s"'%old_name,'android:versionName="%s"'%re.search(r'android:versionName="([^"]+)"',cur_man).group(1))
        check('manifest except version',expected==cur_man)


