package dash.mfa;

/**
 * Browser side of the passkey flows (one small inline script, no library). It talks to the endpoints of
 * {@link TwoFactorHttp} and exposes {@code window.DashPasskey} with {@code supported}, {@code login()},
 * {@code ticket(ticket)} and {@code register(name)}; each returns a promise and never throws a raw error text into the page.
 */
public final class PasskeyScript {
    private PasskeyScript() {
    }

    public static final String SCRIPT = "<script>(function(){"
            + "var B={d:function(s){s=s.replace(/-/g,'+').replace(/_/g,'/');while(s.length%4)s+='=';var r=atob(s),a=new Uint8Array(r.length);"
            + "for(var i=0;i<r.length;i++)a[i]=r.charCodeAt(i);return a.buffer;},"
            + "e:function(b){var a=new Uint8Array(b),s='';for(var i=0;i<a.length;i++)s+=String.fromCharCode(a[i]);"
            + "return btoa(s).replace(/\\+/g,'-').replace(/\\//g,'_').replace(/=+$/,'');}};"
            + "function post(url,obj){return fetch(url,{method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/json',"
            + "'X-Requested-With':'dash'},body:JSON.stringify(obj||{})}).then(function(r){return r.json().catch(function(){return {ok:false};})"
            + ".then(function(j){j.status=r.status;return j;});});}"
            + "function fixList(l){(l||[]).forEach(function(c){c.id=B.d(c.id);});}"
            + "function go(u){location.href=(window.dashUrl?window.dashUrl(u):u);}"
            + "var supported=!!(window.PublicKeyCredential&&navigator.credentials&&navigator.credentials.get);"
            + "function assertion(cred){var r=cred.response;return {id:cred.id,clientDataJSON:B.e(r.clientDataJSON),"
            + "authenticatorData:B.e(r.authenticatorData),signature:B.e(r.signature),userHandle:r.userHandle?B.e(r.userHandle):''};}"
            + "function getWith(optionsUrl,body,finishUrl,extra){return post(optionsUrl,body).then(function(o){"
            + "if(!o.ok)return {ok:false,reason:'options'};var pk=o.publicKey;pk.challenge=B.d(pk.challenge);fixList(pk.allowCredentials);"
            + "return navigator.credentials.get({publicKey:pk}).then(function(cred){var a=assertion(cred);for(var k in extra)a[k]=extra[k];"
            + "return post(finishUrl,a);});}).catch(function(){return {ok:false,reason:'cancelled'};});}"
            + "window.DashPasskey={supported:supported,"
            + "login:function(){return getWith('/webauthn/login/options',{},'/webauthn/login/finish',{}).then(function(r){if(r.ok&&r.redirect)go(r.redirect);return r;});},"
            + "ticket:function(t){return getWith('/webauthn/ticket/options',{ticket:t},'/webauthn/ticket/finish',{ticket:t}).then(function(r){if(r.ok&&r.redirect)go(r.redirect);return r;});},"
            + "register:function(name,password){return post('/webauthn/register/options',{password:password||''}).then(function(o){if(!o.ok)return {ok:false,reason:o.error||'options'};"
            + "var pk=o.publicKey;pk.challenge=B.d(pk.challenge);pk.user.id=B.d(pk.user.id);fixList(pk.excludeCredentials);"
            + "return navigator.credentials.create({publicKey:pk}).then(function(cred){var r=cred.response;"
            + "return post('/webauthn/register/finish',{name:name||'',id:cred.id,clientDataJSON:B.e(r.clientDataJSON),attestationObject:B.e(r.attestationObject)});});})"
            + ".catch(function(){return {ok:false,reason:'cancelled'};});}};"
            + "})();</script>";
}
