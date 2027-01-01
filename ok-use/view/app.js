"use strict";
const $ = id => document.getElementById(id);
const python = "OK_USE_PYTHON";
const labels = {off:"关闭", prompt:"每次询问", full:"始终授权"};
const modes = [...document.querySelectorAll("input")];
const pending = new Map();
let serial=0, busy=false, current=null;
function rpc(method, params) {
  return new Promise((resolve,reject)=>{
    const id=++serial;
    const timer=setTimeout(()=>{pending.delete(id);reject(Error("连接超时，请检查 Cage 插件权限并刷新。"));},30000);
    pending.set(id, msg=>{
      clearTimeout(timer);
      if(msg.error) reject(Error(msg.error.message));
      else resolve(msg.result);
    });
    window.parent.postMessage({jsonrpc:"2.0",id,method,params},"*");
  });
}
function theme(t){
  for(const [key,v] of Object.entries(t?.tokens || {}))
    document.documentElement.style.setProperty("--"+key,v);
}
window.addEventListener("message",e=>{
  const m=e.data;
  if(e.source!==window.parent || m?.jsonrpc!=="2.0") return;
  if(m.method==="ui/themeChanged") return theme(m.params);
  if(m.method==="ui/visibilityChanged" && m.params.visible && !busy && current) reload();
  const done=pending.get(m.id);
  if(done){pending.delete(m.id);done(m);}
});
async function call(name,args={}){
  const r=await rpc("tools/call",{name,arguments:args});
  const text=r.content?.find(c=>c.type==="text")?.text;
  if(r.isError) throw Error(text || "调用失败");
  return r.structuredContent || (text ? JSON.parse(text) : r);
}
const setup=m=>"-I -m ok_use setup --agent codex --keep-builtin --auto-update off --auto-approve no --admin "+m;
const selected=()=>modes.find(x=>x.checked)?.value;
$("status").textContent="& '"+python+"' -I -m ok_use status";
function controls(){
  modes.forEach(x=>x.disabled=busy);
  $("refresh").disabled=busy;
  $("save").disabled=busy || !current || !selected();
  $("manual").textContent=selected() ? "& '"+python+"' "+setup(selected()) : "请先选择模式";
}
function message(text,bad=false){
  $("msg").textContent=text;
  $("msg").classList.toggle("bad",bad);
}
async function read(){
  const data=await call("get_status");
  if(!Object.hasOwn(labels,data.admin_mode)) throw Error("未能读取原生权限模式");
  current=data.admin_mode;
  $("state").textContent=data.elevated ? "已连接 · 管理员" : "已连接 · 普通用户";
  $("version").textContent="ok-use "+(data.update?.current || "");
  $("mode").textContent="当前设置 · "+labels[current];
  modes.forEach(x=>x.checked=x.value===current);
  message((current==="full")!==Boolean(data.elevated) ? "配置与进程权限不同，请检查计划任务并重连两个客户端。":"");
}
async function run(fn){
  if(busy)return;
  busy=true;controls();
  try{await fn();}
  catch(e){current=null;$("state").textContent="待重新连接";$("mode").textContent="状态未确认";message(e.message,true);}
  finally{busy=false;controls();}
}
function reload(){return run(read);}
$("refresh").onclick=reload;
modes.forEach(x=>x.onchange=controls);
$("save").onclick=()=>run(async()=>{
  const mode=selected();
  if(!Object.hasOwn(labels,mode))return;
  const answer=await rpc("ui/confirm",{title:"应用「"+labels[mode]+"」？",
    message:(mode==="full"?"同一账户下的其他程序也可获得管理员能力。":"")+
    "将启动原生 setup，同步 Codex 配置与 Skill，保留内置工具，关闭自动更新和工具自动批准。请完成可能出现的 Windows 确认。",
    confirmLabel:"运行官方设置",danger:mode==="full"});
  if(answer!==true && answer?.confirmed!==true && answer?.ok!==true)return;
  message("正在启动官方设置…");
  await call("launch",{target:python,arguments:setup(mode),cwd:python.replace(/\/Scripts\/python\.exe$/,"")});
  await read();
  message("已发起设置。请完成 Windows 提示，再刷新核对。切换始终授权后需重连 Claude 和 Codex。若取消 UAC，请重新应用原模式。");
});
run(async()=>{theme((await rpc("ui/initialize",{protocolVersion:1})).theme);await read();});
