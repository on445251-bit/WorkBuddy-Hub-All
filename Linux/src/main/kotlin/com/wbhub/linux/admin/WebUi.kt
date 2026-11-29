package com.wbhub.linux.admin

/**
 * The admin page, as one self-contained document.
 *
 * It is a single file with no build step and no external requests, because the
 * place it runs is a machine the user may have just booted: a page that needs a
 * CDN is a page that shows nothing when the network is the thing being
 * debugged.
 *
 * The script avoids template literals and the usual `$` helper on purpose —
 * this string is embedded in Kotlin, where `$` starts an interpolation.
 */
object WebUi {

    val HTML: String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>WorkBuddy Hub · 管理</title>
<style>
:root{
  --bg:#0e1014;--card:#161a22;--card2:#1b202a;--line:#252b38;
  --text:#e8ebf2;--muted:#8b93a7;--accent:#4f8cff;--ok:#3ecf8e;
  --warn:#f5a524;--err:#f0616d;--sel:#1d2432;
}
@media (prefers-color-scheme:light){
  :root{--bg:#f4f6fa;--card:#fff;--card2:#f7f9fd;--line:#e2e6ef;
    --text:#141821;--muted:#5d6577;--accent:#2563eb;--ok:#0f9d63;
    --warn:#b45309;--err:#d33b48;--sel:#eef3fe;}
}
*{box-sizing:border-box}
html,body{margin:0;padding:0;background:var(--bg);color:var(--text);
  font:14px/1.5 -apple-system,BlinkMacSystemFont,"Segoe UI","Noto Sans CJK SC","PingFang SC","Microsoft YaHei",sans-serif;
  -webkit-font-smoothing:antialiased}
a{color:var(--accent);text-decoration:none}
.wrap{max-width:1080px;margin:0 auto;padding:22px 18px 60px}
header{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin-bottom:18px}
.brand{font-size:17px;font-weight:650;letter-spacing:.2px}
.brand span{color:var(--muted);font-weight:400;font-size:13px;margin-left:6px}
.pill{display:inline-flex;align-items:center;gap:6px;padding:4px 11px;border-radius:999px;
  font-size:12px;font-weight:600;border:1px solid var(--line);background:var(--card)}
.dot{width:7px;height:7px;border-radius:50%;background:var(--muted)}
.pill.on .dot{background:var(--ok);box-shadow:0 0 0 3px rgba(62,207,142,.18)}
.pill.off .dot{background:var(--warn)}
.spacer{flex:1}
.tabs{display:flex;gap:4px;border-bottom:1px solid var(--line);margin-bottom:18px;flex-wrap:wrap}
.tab{padding:9px 14px;border:0;background:none;color:var(--muted);font:inherit;font-weight:550;
  cursor:pointer;border-bottom:2px solid transparent;margin-bottom:-1px}
.tab:hover{color:var(--text)}
.tab.active{color:var(--text);border-bottom-color:var(--accent)}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(156px,1fr));gap:12px}
.card{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:16px}
.card h3{margin:0 0 12px;font-size:13px;font-weight:600;color:var(--muted);
  text-transform:none;letter-spacing:.3px}
.stat{font-size:22px;font-weight:650;letter-spacing:-.2px}
.stat.small{font-size:16px}
.sub{font-size:12px;color:var(--muted);margin-top:3px;word-break:break-all}
.row{display:flex;gap:8px;flex-wrap:wrap;margin-top:12px}
.btn{display:inline-flex;align-items:center;gap:6px;padding:7px 13px;border-radius:8px;
  border:1px solid var(--line);background:var(--card2);color:var(--text);font:inherit;
  font-weight:550;font-size:13px;cursor:pointer;transition:.14s}
.btn:hover{border-color:var(--accent);color:var(--accent)}
.btn.primary{background:var(--accent);border-color:var(--accent);color:#fff}
.btn.primary:hover{filter:brightness(1.08);color:#fff}
.btn.danger:hover{border-color:var(--err);color:var(--err)}
.btn:disabled{opacity:.45;cursor:not-allowed}
.mono{font-family:ui-monospace,SFMono-Regular,"SF Mono",Menlo,Consolas,monospace;font-size:12.5px}
table{width:100%;border-collapse:collapse;font-size:13px}
th{text-align:left;font-weight:600;color:var(--muted);font-size:12px;padding:8px 10px;
  border-bottom:1px solid var(--line);white-space:nowrap}
td{padding:8px 10px;border-bottom:1px solid var(--line);white-space:nowrap}
tr:last-child td{border-bottom:0}
tbody tr:hover{background:var(--sel)}
.tblwrap{overflow:auto;max-height:60vh;border:1px solid var(--line);border-radius:12px;background:var(--card)}
.tag{display:inline-block;padding:1px 7px;border-radius:6px;font-size:11px;font-weight:600;
  border:1px solid var(--line);color:var(--muted)}
.tag.ok{color:var(--ok);border-color:rgba(62,207,142,.35)}
.tag.err{color:var(--err);border-color:rgba(240,97,109,.35)}
.acct{display:flex;align-items:center;gap:12px;padding:12px 0;border-bottom:1px solid var(--line)}
.acct:last-child{border-bottom:0}
.acct .name{font-weight:600}
.acct .meta{font-size:12px;color:var(--muted)}
.acct .grow{flex:1;min-width:0}
.region{font-size:12px;font-weight:650;color:var(--muted);margin:16px 0 4px;letter-spacing:.4px}
.region:first-child{margin-top:0}
.field{display:flex;align-items:center;gap:14px;padding:11px 0;border-bottom:1px solid var(--line)}
.field:last-child{border-bottom:0}
.field label{flex:0 0 150px;font-size:13px}
.field .hint{font-size:12px;color:var(--muted);flex:1;min-width:0}
input[type=text],input[type=password],input[type=number]{width:100%;max-width:260px;
  padding:7px 10px;border-radius:8px;border:1px solid var(--line);background:var(--bg);
  color:var(--text);font:inherit;font-size:13px}
input:focus{outline:none;border-color:var(--accent)}
.switch{position:relative;width:40px;height:22px;flex:0 0 auto}
.switch input{opacity:0;width:0;height:0}
.slider{position:absolute;inset:0;background:var(--line);border-radius:999px;cursor:pointer;transition:.18s}
.slider:before{content:"";position:absolute;width:16px;height:16px;left:3px;top:3px;
  background:var(--text);border-radius:50%;transition:.18s}
.switch input:checked + .slider{background:var(--accent)}
.switch input:checked + .slider:before{transform:translateX(18px);background:#fff}
.toast{position:fixed;left:50%;bottom:26px;transform:translateX(-50%) translateY(20px);
  background:var(--card);border:1px solid var(--line);border-radius:10px;padding:11px 18px;
  font-size:13px;opacity:0;pointer-events:none;transition:.22s;max-width:80vw;z-index:50;
  box-shadow:0 12px 30px rgba(0,0,0,.28)}
.toast.show{opacity:1;transform:translateX(-50%) translateY(0)}
.toast.err{border-color:var(--err);color:var(--err)}
.modal{position:fixed;inset:0;background:rgba(0,0,0,.55);display:none;align-items:center;
  justify-content:center;z-index:60;padding:20px}
.modal.show{display:flex}
.modal .card{max-width:420px;width:100%}
.modal h2{margin:0 0 6px;font-size:16px}
.modal p{margin:0 0 14px;color:var(--muted);font-size:13px}
.urlbox{background:var(--bg);border:1px solid var(--line);border-radius:8px;padding:10px;
  font-family:ui-monospace,Menlo,Consolas,monospace;font-size:12px;word-break:break-all;
  max-height:120px;overflow:auto}
.hidden{display:none}
.empty{color:var(--muted);padding:26px 0;text-align:center;font-size:13px}
footer{margin-top:26px;color:var(--muted);font-size:12px;text-align:center}
</style>
</head>
<body>
<div class="wrap">
  <header>
    <div class="brand">WorkBuddy Hub<span>Linux · 在线管理</span></div>
    <div id="pill" class="pill"><i class="dot"></i><span id="pillText">连接中</span></div>
    <div class="spacer"></div>
    <button class="btn" id="btnToken">令牌</button>
  </header>

  <div class="tabs">
    <button class="tab active" data-tab="status">状态</button>
    <button class="tab" data-tab="accounts">账号</button>
    <button class="tab" data-tab="bridge">端点</button>
    <button class="tab" data-tab="calls">记录</button>
    <button class="tab" data-tab="settings">设置</button>
  </div>

  <section id="tab-status">
    <div class="grid" id="statusCards"></div>
    <div class="card" style="margin-top:12px">
      <h3>服务控制</h3>
      <div class="row" style="margin-top:0">
        <button class="btn primary" id="btnStart">启动服务</button>
        <button class="btn" id="btnStop">停止服务</button>
        <button class="btn" id="btnRestart">重启服务</button>
        <button class="btn" id="btnRefresh">刷新模型与余额</button>
      </div>
      <div id="urlList" class="sub" style="margin-top:12px"></div>
    </div>
    <div class="card" style="margin-top:12px" id="loginCard">
      <h3>登录</h3>
      <div id="loginBody"></div>
    </div>
    <div class="card" style="margin-top:12px">
      <h3>最近调用</h3>
      <div id="recentCalls"></div>
    </div>
  </section>

  <section id="tab-accounts" class="hidden">
    <div class="card">
      <h3>账号</h3>
      <div id="accountList"></div>
      <div class="row">
        <button class="btn primary" id="btnLoginCn">登录国内版</button>
        <button class="btn" id="btnLoginGlobal">登录国际版</button>
        <button class="btn" id="btnCheckin">当前账号签到</button>
        <button class="btn" id="btnCheckinAll">全部账号签到</button>
      </div>
      <div class="row">
        <button class="btn" data-routine="streak">连登管家</button>
        <button class="btn" data-routine="activity">活跃上报</button>
        <button class="btn" data-routine="travel">猫猫旅行</button>
        <button class="btn" data-routine="night">夜猫子</button>
      </div>
    </div>
  </section>

  <section id="tab-bridge" class="hidden">
    <div class="card">
      <h3>端点设置</h3>
      <div id="bridgeForm"></div>
      <div class="row">
        <button class="btn primary" id="btnSaveBridge">保存</button>
        <button class="btn" id="btnIssuer">导出 CA 证书</button>
      </div>
    </div>
  </section>

  <section id="tab-calls" class="hidden">
    <div class="grid" id="callStats"></div>
    <div class="tblwrap" style="margin-top:12px">
      <table>
        <thead><tr>
          <th>时间</th><th>模型</th><th>提示</th><th>补全</th><th>积分</th><th>来源</th><th>账号</th>
        </tr></thead>
        <tbody id="callRows"></tbody>
      </table>
    </div>
    <div class="row">
      <button class="btn" id="btnReloadCalls">刷新</button>
      <button class="btn danger" id="btnClearCalls">清空记录</button>
      <button class="btn danger" id="btnClearTotals">重置累计</button>
    </div>
  </section>

  <section id="tab-settings" class="hidden">
    <div class="card">
      <h3>服务设置</h3>
      <div id="settingsForm"></div>
      <div class="row"><button class="btn primary" id="btnSaveSettings">保存</button></div>
    </div>
    <div class="card" style="margin-top:12px">
      <h3>管理令牌</h3>
      <div class="field">
        <label>令牌</label>
        <input type="text" id="adminToken" class="mono" spellcheck="false">
        <div class="hint">改动后需要重新填写本页令牌</div>
      </div>
      <div class="row">
        <button class="btn" id="btnRotate">重新生成</button>
        <button class="btn" id="btnSaveToken">保存令牌</button>
      </div>
    </div>
    <div class="card" style="margin-top:12px">
      <h3>数据目录</h3>
      <div class="sub mono" id="dataDir">—</div>
    </div>
  </section>

  <footer>WorkBuddy Hub · Linux 版 · 所有改动立即生效</footer>
</div>

<div class="toast" id="toast"></div>

<div class="modal" id="authModal">
  <div class="card">
    <h2>需要管理令牌</h2>
    <p>令牌在终端界面的「设置」页，或数据目录的 settings.properties 里。</p>
    <input type="text" id="tokenInput" class="mono" placeholder="粘贴令牌" spellcheck="false">
    <div class="row"><button class="btn primary" id="btnTokenSave">进入</button></div>
  </div>
</div>

<script>
(function(){
  'use strict';
  var el = function(id){ return document.getElementById(id); };
  var state = { data:null, tab:'status' };
  var token = localStorage.getItem('wbhub.token') || '';

  // A token in the URL is how a link from the terminal arrives: it is moved
  // into storage and stripped from the address bar so it does not end up in a
  // screenshot or a shell history. The fragment is read first, because
  // stripping the query rewrites the whole URL and would take it with it.
  var startTab = '';
  try {
    startTab = location.hash.replace('#', '');
    var params = new URLSearchParams(location.search);
    var fromUrl = params.get('token');
    if (fromUrl) {
      token = fromUrl;
      localStorage.setItem('wbhub.token', token);
      history.replaceState(null, '', location.pathname + (startTab ? '#' + startTab : ''));
    }
  } catch (e) { /* older browser, nothing to strip */ }

  function esc(v){
    return String(v == null ? '' : v)
      .replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;')
      .replace(/"/g,'&quot;');
  }

  function toast(msg, bad){
    var t = el('toast');
    t.textContent = msg;
    t.className = 'toast show' + (bad ? ' err' : '');
    clearTimeout(t._timer);
    t._timer = setTimeout(function(){ t.className = 'toast'; }, 3200);
  }

  function showAuth(){
    el('authModal').classList.add('show');
    el('tokenInput').value = token;
    setTimeout(function(){ el('tokenInput').focus(); }, 40);
  }

  function api(path, opts){
    opts = opts || {};
    var headers = { 'Authorization': 'Bearer ' + token };
    if (opts.body) headers['Content-Type'] = 'application/json';
    return fetch(path, {
      method: opts.method || 'GET',
      headers: headers,
      body: opts.body ? JSON.stringify(opts.body) : undefined
    }).then(function(res){
      if (res.status === 401) {
        showAuth();
        throw new Error('unauthorized');
      }
      if (!res.ok) {
        return res.text().then(function(t){ throw new Error(t || ('HTTP ' + res.status)); });
      }
      return res.json();
    });
  }

  function fmt(n, digits){
    if (n == null) return '—';
    var v = Number(n);
    if (!isFinite(v)) return '—';
    return v.toLocaleString('zh-CN', { maximumFractionDigits: digits == null ? 0 : digits });
  }

  function fmtTime(ts){
    var d = new Date(ts);
    var pad = function(x){ return (x < 10 ? '0' : '') + x; };
    return pad(d.getMonth() + 1) + '-' + pad(d.getDate()) + ' ' +
      pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
  }

  // ---------------------------------------------------------------- //
  // Status
  // ---------------------------------------------------------------- //

  function renderStatus(d){
    var pill = el('pill');
    pill.className = 'pill ' + (d.bridge.running ? 'on' : 'off');
    el('pillText').textContent = d.bridge.running ? ('运行中 :' + d.bridge.port) : '已停止';

    var acct = d.account;
    var bal = d.balance;
    var cards = [
      { label:'服务', value: d.bridge.running ? '运行中' : '已停止',
        sub: d.bridge.running ? ('监听 :' + d.bridge.port) : '未启动' },
      { label:'请求', value: fmt(d.bridge.requests), sub: '局域网 ' + fmt(d.bridge.remote) + ' 次' },
      { label:'账号', value: acct ? acct.label : '未登录',
        sub: acct ? (acct.region === 'GLOBAL' ? '国际版' : '国内版') + ' · ' + acct.expiry : '先在账号页登录' },
      { label:'余额', value: bal ? (bal.unlimited ? '不限量' : fmt(bal.total, 2)) : '—',
        sub: !bal ? '尚未查询' : (bal.cycleEnd ? ('周期至 ' + bal.cycleEnd) : '积分') },
      { label:'模型', value: fmt(d.models.length), sub: '可用模型' },
      { label:'累计', value: fmt(d.totals.calls) + ' 次',
        sub: fmt(d.totals.prompt + d.totals.completion) + ' tokens' }
    ];
    el('statusCards').innerHTML = cards.map(function(c){
      return '<div class="card"><h3>' + esc(c.label) + '</h3>' +
        '<div class="stat small">' + esc(c.value) + '</div>' +
        '<div class="sub">' + esc(c.sub) + '</div></div>';
    }).join('');

    el('urlList').innerHTML = (d.bridge.urls || []).map(function(u){
      return '<div class="mono">' + esc(u) + '</div>';
    }).join('');

    el('btnStart').disabled = d.bridge.running;
    el('btnStop').disabled = !d.bridge.running;

    renderLogin(d);
    renderRecent(d);
  }

  function renderLogin(d){
    var body = el('loginBody');
    var login = d.login || { state:'idle' };
    if (login.state === 'waiting') {
      body.innerHTML = '<p class="sub" style="margin:0 0 10px">在浏览器打开下面的地址完成授权，完成后这里会自动继续。</p>' +
        '<div class="urlbox mono">' + esc(login.url) + '</div>' +
        '<div class="row"><button class="btn primary" id="btnLoginOpen">打开链接</button>' +
        '<button class="btn" id="btnLoginCopy">复制链接</button></div>';
      el('btnLoginOpen').onclick = function(){ api('/api/login/open', { method:'POST' }); };
      el('btnLoginCopy').onclick = function(){
        if (navigator.clipboard) navigator.clipboard.writeText(login.url).then(function(){ toast('链接已复制'); });
      };
      return;
    }
    if (login.state === 'failed') {
      body.innerHTML = '<p class="sub" style="margin:0;color:var(--err)">登录失败：' + esc(login.message) + '</p>' +
        '<div class="row"><button class="btn" id="btnLoginDismiss">关闭</button></div>';
      el('btnLoginDismiss').onclick = function(){ api('/api/login/dismiss', { method:'POST' }).then(load); };
      return;
    }
    if (login.state === 'done') {
      body.innerHTML = '<p class="sub" style="margin:0;color:var(--ok)">登录成功：' + esc(login.message) + '</p>';
      return;
    }
    body.innerHTML = '<p class="sub" style="margin:0">当前没有进行中的登录。到「账号」页选择国内版或国际版开始。</p>';
  }

  function renderRecent(d){
    var list = d.recent || [];
    if (!list.length) {
      el('recentCalls').innerHTML = '<div class="empty">还没有调用记录</div>';
      return;
    }
    el('recentCalls').innerHTML = list.map(function(c){
      return '<div class="acct"><span class="tag ' + (c.ok ? 'ok' : 'err') + '">' +
        (c.ok ? '成功' : '失败') + '</span>' +
        '<div class="grow"><div class="name mono">' + esc(c.model || '—') + '</div>' +
        '<div class="meta">' + esc(fmtTime(c.ts)) + ' · ' +
        fmt(c.prompt) + '/' + fmt(c.completion) + ' tokens</div></div>' +
        '<div class="mono">' + (c.ok ? fmt(c.credits, 3) : '—') + '</div></div>';
    }).join('');
  }

  // ---------------------------------------------------------------- //
  // Accounts
  // ---------------------------------------------------------------- //

  function renderAccounts(d){
    var regions = [['CN','国内版'], ['GLOBAL','国际版']];
    var html = '';
    regions.forEach(function(pair){
      var list = (d.accounts && d.accounts[pair[0]]) || [];
      html += '<div class="region">' + pair[1] + '</div>';
      if (!list.length) {
        html += '<div class="empty" style="padding:14px 0">还没有账号</div>';
        return;
      }
      list.forEach(function(a){
        html += '<div class="acct">' +
          '<span class="tag ' + (a.active ? 'ok' : '') + '">' + (a.active ? '当前' : '备用') + '</span>' +
          '<div class="grow"><div class="name">' + esc(a.label) + '</div>' +
          '<div class="meta mono">' + esc(a.uid || a.id) + ' · ' + esc(a.expiry) + '</div></div>' +
          '<button class="btn" data-switch="' + esc(a.id) + '" data-region="' + pair[0] + '">切换</button>' +
          '<button class="btn danger" data-del="' + esc(a.id) + '">删除</button>' +
          '</div>';
      });
    });
    el('accountList').innerHTML = html;

    Array.prototype.forEach.call(el('accountList').querySelectorAll('[data-switch]'), function(b){
      b.onclick = function(){
        api('/api/accounts/switch', { method:'POST',
          body:{ id: b.getAttribute('data-switch'), region: b.getAttribute('data-region') } })
          .then(function(){ toast('已切换账号'); load(); });
      };
    });
    Array.prototype.forEach.call(el('accountList').querySelectorAll('[data-del]'), function(b){
      b.onclick = function(){
        if (!confirm('删除这个账号？')) return;
        api('/api/accounts/delete', { method:'POST', body:{ id: b.getAttribute('data-del') } })
          .then(function(){ toast('已删除'); load(); });
      };
    });
  }

  // ---------------------------------------------------------------- //
  // Settings forms
  // ---------------------------------------------------------------- //

  var BRIDGE_FIELDS = [
    { key:'port', label:'端口', type:'int', hint:'HTTPS 用端口+1' },
    { key:'apiKey', label:'API Key', type:'text', hint:'本机客户端使用' },
    { key:'lanEnabled', label:'局域网', type:'bool', hint:'允许局域网设备访问' },
    { key:'lanKey', label:'LAN Key', type:'text', hint:'局域网设备使用' },
    { key:'httpsEnabled', label:'HTTPS', type:'bool', hint:'在端口+1上再开一个 TLS 监听' },
    { key:'formatAnthropic', label:'Anthropic 方言', type:'bool', hint:'/v1/messages' },
    { key:'formatResponses', label:'Responses 方言', type:'bool', hint:'/v1/responses' },
    { key:'disguiseIdentity', label:'伪装身份', type:'bool', hint:'改写客户端自报身份，否则上游会拒绝' },
    { key:'aggregateNonStream', label:'聚合非流式', type:'bool', hint:'上游只有流式，打开后首字变慢' },
    { key:'captureBlocked', label:'记录拦截', type:'bool', hint:'被拒绝时把请求存到数据目录' }
  ];

  var SERVICE_FIELDS = [
    { key:'adminEnabled', label:'管理服务', type:'bool', hint:'本页面本身的开关' },
    { key:'adminPort', label:'管理端口', type:'int', hint:'本页面监听端口' },
    { key:'adminLan', label:'局域网管理', type:'bool', hint:'允许从局域网打开本页' },
    { key:'autoStartBridge', label:'自动启动', type:'bool', hint:'进程启动时自动开服务' },
    { key:'callLogLimit', label:'保留记录', type:'int', hint:'调用记录条数上限' }
  ];

  function renderForm(target, fields, data){
    var s = data.settings || {};
    el(target).innerHTML = fields.map(function(f){
      if (f.type === 'bool') {
        return '<div class="field"><label>' + esc(f.label) + '</label>' +
          '<div class="switch"><input type="checkbox" data-key="' + f.key + '"' +
          (s[f.key] ? ' checked' : '') + '><span class="slider"></span></div>' +
          '<div class="hint">' + esc(f.hint) + '</div></div>';
      }
      return '<div class="field"><label>' + esc(f.label) + '</label>' +
        '<input type="' + (f.type === 'int' ? 'number' : 'text') + '" data-key="' + f.key + '"' +
        ' value="' + esc(s[f.key]) + '">' +
        '<div class="hint">' + esc(f.hint) + '</div></div>';
    }).join('');
  }

  function collectForm(target){
    var out = {};
    Array.prototype.forEach.call(el(target).querySelectorAll('[data-key]'), function(input){
      var key = input.getAttribute('data-key');
      out[key] = input.type === 'checkbox' ? input.checked : input.value;
    });
    return out;
  }

  // ---------------------------------------------------------------- //
  // Calls
  // ---------------------------------------------------------------- //

  function renderCalls(d){
    var t = d.totals || {};
    el('callStats').innerHTML = [
      { label:'成功', value: fmt(t.calls) },
      { label:'失败', value: fmt(t.failures) },
      { label:'Tokens', value: fmt((t.prompt || 0) + (t.completion || 0)) },
      { label:'积分', value: fmt(t.credits, 2) }
    ].map(function(c){
      return '<div class="card"><h3>' + esc(c.label) + '</h3><div class="stat">' +
        esc(c.value) + '</div></div>';
    }).join('');

    var rows = d.calls || [];
    if (!rows.length) {
      el('callRows').innerHTML = '<tr><td colspan="7"><div class="empty">还没有调用记录</div></td></tr>';
      return;
    }
    el('callRows').innerHTML = rows.map(function(c){
      return '<tr><td class="mono">' + esc(fmtTime(c.ts)) + '</td>' +
        '<td class="mono">' + esc(c.model || '—') + '</td>' +
        '<td>' + fmt(c.prompt) + '</td><td>' + fmt(c.completion) + '</td>' +
        '<td>' + (c.ok ? fmt(c.credits, 3) : '—') + '</td>' +
        '<td>' + esc(c.sourceIp || '本机') + '</td>' +
        '<td>' + esc(c.account || '—') + '</td></tr>';
    }).join('');
  }

  // ---------------------------------------------------------------- //
  // Wiring
  // ---------------------------------------------------------------- //

  function load(){
    return api('/api/status').then(function(d){
      state.data = d;
      renderStatus(d);
      renderAccounts(d);
      renderForm('bridgeForm', BRIDGE_FIELDS, d);
      renderForm('settingsForm', SERVICE_FIELDS, d);
      el('adminToken').value = d.settings.adminToken || '';
      el('dataDir').textContent = d.dataDir || '—';
      if (state.tab === 'calls') loadCalls();
      return d;
    }).catch(function(e){
      if (e.message !== 'unauthorized') {
        el('pillText').textContent = '连接失败';
        el('pill').className = 'pill off';
      }
    });
  }

  function loadCalls(){
    return api('/api/calls?limit=150').then(renderCalls).catch(function(){});
  }

  function post(path, body, message){
    return api(path, { method:'POST', body: body || {} }).then(function(d){
      if (message) toast(message);
      if (d && d.settings) { state.data = d; renderStatus(d); }
      return d;
    }).catch(function(e){
      if (e.message !== 'unauthorized') toast('操作失败：' + e.message, true);
    });
  }

  // A tab is a place, not a transient state: the fragment makes the address
  // bar describe what is on screen, so a link can be sent to someone else.
  function setTab(name, push){
    if (['status','accounts','bridge','calls','settings'].indexOf(name) < 0) name = 'status';
    state.tab = name;
    Array.prototype.forEach.call(document.querySelectorAll('.tab'), function(b){
      b.classList.toggle('active', b.getAttribute('data-tab') === name);
    });
    ['status','accounts','bridge','calls','settings'].forEach(function(item){
      el('tab-' + item).classList.toggle('hidden', item !== name);
    });
    if (push) {
      try { history.replaceState(null, '', location.pathname + location.search + '#' + name); } catch (e) {}
    }
    if (name === 'calls') loadCalls();
  }

  Array.prototype.forEach.call(document.querySelectorAll('.tab'), function(button){
    button.onclick = function(){ setTab(button.getAttribute('data-tab'), true); };
  });

  el('btnStart').onclick = function(){ post('/api/bridge', { action:'start' }, '服务已启动').then(load); };
  el('btnStop').onclick = function(){ post('/api/bridge', { action:'stop' }, '服务已停止').then(load); };
  el('btnRestart').onclick = function(){ post('/api/bridge', { action:'restart' }, '服务已重启').then(load); };
  el('btnRefresh').onclick = function(){ post('/api/refresh', { what:'all' }, '正在刷新'); };

  el('btnLoginCn').onclick = function(){
    post('/api/login', { region:'CN' }, '正在获取登录链接').then(function(){ setTimeout(load, 800); });
  };
  el('btnLoginGlobal').onclick = function(){
    post('/api/login', { region:'GLOBAL' }, '正在获取登录链接').then(function(){ setTimeout(load, 800); });
  };
  el('btnCheckin').onclick = function(){
    post('/api/checkin', { all:false }, '签到已提交').then(function(){ setTimeout(load, 1200); });
  };
  el('btnCheckinAll').onclick = function(){
    post('/api/checkin', { all:true }, '全部账号签到已提交').then(function(){ setTimeout(load, 1500); });
  };
  Array.prototype.forEach.call(document.querySelectorAll('[data-routine]'), function(button){
    button.onclick = function(){
      post('/api/routine', { kind: button.getAttribute('data-routine') }, '任务已提交')
        .then(function(){ setTimeout(load, 1500); });
    };
  });

  el('btnSaveBridge').onclick = function(){
    post('/api/settings', collectForm('bridgeForm'), '端点设置已保存').then(load);
  };
  el('btnSaveSettings').onclick = function(){
    post('/api/settings', collectForm('settingsForm'), '设置已保存').then(load);
  };
  el('btnIssuer').onclick = function(){
    api('/api/issuer', { method:'POST' }).then(function(d){
      toast(d.ok ? ('CA 已导出：' + d.path) : '还没有证书，先开启 HTTPS 并启动一次', !d.ok);
    });
  };

  el('btnReloadCalls').onclick = function(){ loadCalls(); };
  el('btnClearCalls').onclick = function(){
    if (!confirm('清空全部调用记录？')) return;
    post('/api/calls/clear', {}, '记录已清空').then(loadCalls);
  };
  el('btnClearTotals').onclick = function(){
    if (!confirm('重置累计统计？')) return;
    post('/api/calls/totals/clear', {}, '累计已重置').then(loadCalls);
  };

  el('btnRotate').onclick = function(){
    if (!confirm('重新生成管理令牌？本页需要重新填写。')) return;
    api('/api/admin/rotate', { method:'POST' }).then(function(d){
      token = d.token;
      localStorage.setItem('wbhub.token', token);
      el('adminToken').value = token;
      toast('令牌已重新生成');
    });
  };
  el('btnSaveToken').onclick = function(){
    var next = el('adminToken').value.trim();
    if (!next) return;
    api('/api/settings', { method:'POST', body:{ adminToken: next } }).then(function(){
      token = next;
      localStorage.setItem('wbhub.token', token);
      toast('令牌已保存');
      load();
    });
  };

  el('btnToken').onclick = showAuth;
  el('btnTokenSave').onclick = function(){
    token = el('tokenInput').value.trim();
    localStorage.setItem('wbhub.token', token);
    el('authModal').classList.remove('show');
    load();
  };
  el('tokenInput').onkeydown = function(e){
    if (e.key === 'Enter') el('btnTokenSave').click();
  };

  // One timer for the whole page: the numbers that move are the ones on the
  // status tab, and a second tab does not need its own poll.
  setInterval(function(){
    if (document.hidden || !token) return;
    load();
  }, 2500);

  if (!token) { showAuth(); } else { setTab(startTab, false); load(); }
})();
</script>
</body>
</html>
""".trimIndent()
}
