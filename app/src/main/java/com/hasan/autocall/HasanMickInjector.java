package com.hasan.autocall;

import android.content.Context;
import android.webkit.WebView;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 10. HasanMickInjector.java
 * Reads and injects ALL 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 booster engines permanently into every box:
 *   - assets/voice/hasan_mick_core.js
 *   - assets/voice/hasan_mick_mixer.js
 *   - assets/voice/personal_mic.js (user personal GitHub mic file)
 *   - Any extra *.js uploaded to assets/voice/ on GitHub
 *   - Active .zip mic pack scripts from ZipPackManager
 */
public class HasanMickInjector {

    private final String coreScript;
    private final String mixerScript;
    private final List<String> extraVoiceScriptNames = new ArrayList<>();
    private final List<String> extraVoiceScripts = new ArrayList<>();
    private ZipPackManager zipPackManager;

    public HasanMickInjector(Context context) {
        this.coreScript = readAsset(context, "voice/hasan_mick_core.js");
        this.mixerScript = readAsset(context, "voice/hasan_mick_mixer.js");
        loadExtraVoiceScripts(context);
    }

    private void loadExtraVoiceScripts(Context context) {
        try {
            String[] names = context.getAssets().list("voice");
            if (names == null || names.length == 0) return;
            Arrays.sort(names);
            // Guarantee personal_mic.js runs first before any additional alphabetical .js files
            List<String> ordered = new ArrayList<>();
            for (String n : names) {
                if ("personal_mic.js".equals(n)) ordered.add(n);
            }
            for (String n : names) {
                if (n == null || !n.toLowerCase().endsWith(".js")) continue;
                if ("hasan_mick_core.js".equals(n) || "hasan_mick_mixer.js".equals(n) || "personal_mic.js".equals(n)) continue;
                ordered.add(n);
            }
            for (String n : ordered) {
                String code = readAsset(context, "voice/" + n);
                if (!code.trim().isEmpty()) {
                    extraVoiceScriptNames.add(n);
                    extraVoiceScripts.add(code);
                }
            }
        } catch (Exception ignored) {}
    }

    public List<String> getLoadedExtraVoiceScripts() {
        return Collections.unmodifiableList(extraVoiceScriptNames);
    }

    public void setZipPackManager(ZipPackManager manager) {
        this.zipPackManager = manager;
    }

    public ZipPackManager getZipPackManager() {
        return this.zipPackManager;
    }

    private String readAsset(Context context, String assetPath) {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = context.getAssets().open(assetPath);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Exception e) {
            return "";
        }
        return sb.toString();
    }

    private String wrapSafeExtraScript(String label, String script) {
        if (script == null || script.trim().isEmpty()) return "";
        String safeLabel = label.replace("'", "");
        return "(function(){try{" + script + "\n}catch(__hasanMicErr){try{console.warn('HASAN_MIC_EXTRA:" + safeLabel + "',__hasanMicErr);}catch(_){}}})();";
    }

    public String getDocumentStartBundle(int boxNumber) {
        String envPatch =
            "(function(){" +
            "window.__HASAN_BOX_ID=" + boxNumber + ";" +
            "try{Object.defineProperty(navigator,'webdriver',{get:()=>undefined});}catch(e){}" +
            // Keep calls & WebRTC audio alive across all 4 boxes when focus moves or app is backgrounded
            "try{Object.defineProperty(document,'hidden',{get:()=>false,configurable:true});" +
            "Object.defineProperty(document,'webkitHidden',{get:()=>false,configurable:true});" +
            "Object.defineProperty(document,'visibilityState',{get:()=>'visible',configurable:true});}catch(e){}" +
            "if(!window.__HASAN_INBOX_LOCK__){window.__HASAN_INBOX_LOCK__=true;" +
            // Keep window.open() login & call windows strictly inside the SAME box
            "window.open=function(u){" +
            "var s=u?String(u):'';" +
            "if(s.indexOf('http://')===0||s.indexOf('https://')===0){window.location.href=s;}" +
            "return window;};" +
            // Rewrite target=_blank Messenger/Facebook links to stay in the SAME box
            "document.addEventListener('click',function(ev){" +
            "var a=ev.target&&ev.target.closest?ev.target.closest('a'):null;" +
            "if(a&&a.getAttribute('target')==='_blank'&&a.href&&" +
            "(a.href.indexOf('http://')===0||a.href.indexOf('https://')===0)){a.setAttribute('target','_self');}" +
            "},true);" +
            "document.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);" +
            "document.addEventListener('webkitvisibilitychange',function(e){e.stopImmediatePropagation();},true);" +
            "document.addEventListener('pagehide',function(e){e.stopImmediatePropagation();},true);" +
            "document.addEventListener('freeze',function(e){e.stopImmediatePropagation();},true);" +
            "}" +
            "})();";
        StringBuilder bundle = new StringBuilder(envPatch);
        if (!coreScript.isEmpty()) bundle.append("\n").append(coreScript);
        if (!mixerScript.isEmpty()) bundle.append("\n").append(mixerScript);
        for (int i = 0; i < extraVoiceScripts.size(); i++) {
            String name = i < extraVoiceScriptNames.size() ? extraVoiceScriptNames.get(i) : ("extra_" + i);
            bundle.append("\n").append(wrapSafeExtraScript(name, extraVoiceScripts.get(i)));
        }
        if (zipPackManager != null) {
            String zipJs = zipPackManager.getActiveJsBundle();
            if (zipJs != null && !zipJs.isEmpty()) {
                bundle.append("\n").append(wrapSafeExtraScript("zip_pack", zipJs));
            }
        }
        return bundle.toString();
    }

    public void injectHasanMick(WebView webView, int boxNumber) {
        webView.evaluateJavascript(getDocumentStartBundle(boxNumber), null);
    }

    public void injectDesktopScaleFix(WebView webView) {
        String cssFix =
            "(function(){var w=Math.max(window.innerWidth||0,document.documentElement.clientWidth||0)||180;" +
            "var sc=Math.min(0.6,Math.max(0.22,w/1180));" +
            "var m=document.querySelector('meta[name=viewport]');" +
            "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
            "m.content='width=1180,initial-scale='+sc.toFixed(3)+',maximum-scale=2.5,user-scalable=yes';" +
            "var s=document.getElementById('hasan-desk-wrap-fix');" +
            "if(!s){s=document.createElement('style');s.id='hasan-desk-wrap-fix';" +
            "s.textContent='html,body{min-width:1180px!important;overflow-x:auto!important;}h1,h2,h3,a,button{word-break:normal!important;overflow-wrap:normal!important;}';" +
            "document.head.appendChild(s);}" +
            "})();";
        webView.evaluateJavascript(cssFix, null);
    }

    public void injectMobileViewportFix(WebView webView) {
        String mobileFix =
            "(function(){var m=document.querySelector('meta[name=viewport]');" +
            "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
            "m.content='width=device-width,initial-scale=1.0,maximum-scale=2.0,user-scalable=yes';})();";
        webView.evaluateJavascript(mobileFix, null);
    }

    public String getSetMickGainJs(float gain) {
        return "(function(){" +
            "if(window.__HASAN_MICK_CONFIG__){window.__HASAN_MICK_CONFIG__.preampGain=" + gain + ";}" +
            "if(window.__HASAN_MICK_ACTIVE_NODES__&&window.__HASAN_MICK_ACTIVE_NODES__.preamp){" +
            "window.__HASAN_MICK_ACTIVE_NODES__.preamp.gain.value=" + gain + ";}" +
            "if(window.__HASAN_MICK_SHARED_INPUT__){" +
            "window.__HASAN_MICK_SHARED_INPUT__.gain.value=Math.max(1.0,Math.min(4.0," + gain + "*0.35));}" +
            "})();";
    }

    public String getJoinCallJs() {
        return "(function(){" +
            "if(window.HasanMickNative&&window.HasanMickNative.onCallDetected){window.HasanMickNative.onCallDetected(true);}" +
            "var docs=[document];" +
            "try{var fr=document.querySelectorAll('iframe');for(var fi=0;fi<fr.length;fi++){try{if(fr[fi].contentDocument)docs.push(fr[fi].contentDocument);}catch(_){}}}catch(_){}" +
            "function isVisible(el){try{if(!el||el.disabled||el.getAttribute('aria-disabled')==='true')return false;var r=el.getBoundingClientRect();return r.width>=6&&r.height>=6;}catch(_){return false;}}" +
            "function getLabel(el){return ((el.innerText||'')+' '+(el.getAttribute('aria-label')||'')+' '+(el.getAttribute('title')||'')+' '+(el.getAttribute('data-testid')||'')).replace(/\\s+/g,' ').toLowerCase().trim();}" +
            "function fireClick(el){try{el.focus();}catch(_){}try{el.dispatchEvent(new MouseEvent('mousedown',{bubbles:true,cancelable:true}));}catch(_){}try{el.dispatchEvent(new MouseEvent('mouseup',{bubbles:true,cancelable:true}));}catch(_){}el.click();}" +
            "var activeKws=['end call','leave call','hang up','disconnect','end audio call','leave group call','কল শেষ','কল কেটে','কেটে দিন','ছেড়ে দিন'];" +
            "var tier1=['join call','join audio','join now','join group','rejoin','answer','accept','কলে যোগ','যোগ দিন','উত্তর দিন','উত্তর'];" +
            "var tier2=['start an audio call','start audio call','start a voice call','start voice call','audio call','voice call','call again','অডিও কল','ভয়েস কল','কল শুরু'];" +
            "var tier3=['join','call','কল'];" +
            "var bad=['end','leave','hang up','disconnect','decline','cancel','video','missed','history','mute','unmute','turn off','settings','options','menu','more','search','info','details','new message','compose','ভিডিও','কল শেষ','কেটে','ছেড়ে','বাতিল','মিসড','মিউট'];" +
            "function hasAny(t,arr){for(var i=0;i<arr.length;i++){if(t.indexOf(arr[i])!==-1)return true;}return false;}" +
            "function exactShort(t,arr){for(var i=0;i<arr.length;i++){if(t===arr[i])return true;}return false;}" +
            "var cands=[];" +
            "for(var di=0;di<docs.length;di++){" +
            "var list=docs[di].querySelectorAll('button,[role=button],a[role=button]');" +
            "for(var bi=0;bi<list.length;bi++){" +
            "var el=list[bi];if(!isVisible(el))continue;" +
            "var t=getLabel(el);if(!t||t.length>90)continue;" +
            "if(hasAny(t,activeKws)&&!hasAny(t,tier1))return 'ALREADY_IN_CALL';" +
            "cands.push({el:el,t:t});}}" +
            "for(var i=0;i<cands.length;i++){var c=cands[i];if(!hasAny(c.t,bad)&&hasAny(c.t,tier1)){fireClick(c.el);return 'JOINED_CONFIRM:'+c.t;}}" +
            "for(var j=0;j<cands.length;j++){var c2=cands[j];if(!hasAny(c2.t,bad)&&hasAny(c2.t,tier2)){fireClick(c2.el);return 'JOINED_START:'+c2.t;}}" +
            "for(var k=0;k<cands.length;k++){var c3=cands[k];if(!hasAny(c3.t,bad)&&c3.t.length<=20&&exactShort(c3.t,tier3)){fireClick(c3.el);return 'JOINED_START:'+c3.t;}}" +
            "return 'NO_CALL_BUTTON';})();";
    }

    public String getEndCallJs() {
        return "(function(){" +
            "var docs=[document];" +
            "try{var fr=document.querySelectorAll('iframe');for(var fi=0;fi<fr.length;fi++){try{if(fr[fi].contentDocument)docs.push(fr[fi].contentDocument);}catch(_){}}}catch(_){}" +
            "function isVisible(el){try{if(!el||el.disabled||el.getAttribute('aria-disabled')==='true')return false;var r=el.getBoundingClientRect();return r.width>=6&&r.height>=6;}catch(_){return false;}}" +
            "function getLabel(el){return ((el.innerText||'')+' '+(el.getAttribute('aria-label')||'')+' '+(el.getAttribute('title')||'')+' '+(el.getAttribute('data-testid')||'')).replace(/\\s+/g,' ').toLowerCase().trim();}" +
            "function fireClick(el){try{el.focus();}catch(_){}try{el.dispatchEvent(new MouseEvent('mousedown',{bubbles:true,cancelable:true}));}catch(_){}try{el.dispatchEvent(new MouseEvent('mouseup',{bubbles:true,cancelable:true}));}catch(_){}el.click();}" +
            "var tier1=['end call','leave call','hang up','disconnect','end audio call','leave group call','decline call','কল শেষ','কল কেটে','কেটে দিন','কল ছাড়ুন','ছেড়ে দিন'];" +
            "var tier2=['leave','decline','end','বাতিল'];" +
            "var cands=[];" +
            "for(var di=0;di<docs.length;di++){" +
            "var list=docs[di].querySelectorAll('button,[role=button],a[role=button]');" +
            "for(var bi=0;bi<list.length;bi++){" +
            "var el=list[bi];if(!isVisible(el))continue;" +
            "var t=getLabel(el);if(!t||t.length>90)continue;" +
            "cands.push({el:el,t:t});}}" +
            "var clicked='';" +
            "for(var i=0;i<cands.length;i++){var c=cands[i];for(var j=0;j<tier1.length;j++){if(c.t.indexOf(tier1[j])!==-1){fireClick(c.el);clicked=c.t;return 'ENDED:'+clicked;}}}" +
            "for(var k=0;k<cands.length;k++){var c2=cands[k];for(var m=0;m<tier2.length;m++){if(c2.t===tier2[m]||c2.t.indexOf('hang')!==-1){fireClick(c2.el);clicked=c2.t;return 'ENDED:'+clicked;}}}" +
            "return 'NO_END_BUTTON';})();";
    }

    public String getSpeakerToggleJs(boolean speakerOn) {
        return "(function(){" +
            "var gain=" + (speakerOn ? "1.0" : "0.0") + ";" +
            "document.querySelectorAll('audio,video').forEach(function(el){el.muted=" + (!speakerOn) + ";el.volume=gain;});" +
            "if(window.__HASAN_MICK_SPEAKER_GAIN){window.__HASAN_MICK_SPEAKER_GAIN.gain.value=gain;}" +
            "})();";
    }
}
