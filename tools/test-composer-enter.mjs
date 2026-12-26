import { testRuntime } from './test-runtime-fixture.mjs';
// 在实际上游 keymap 上施加 APK 的同一份补丁，检查输入法、候选菜单和快捷提交。
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import vm from 'node:vm';
import test from 'node:test';
import assert from 'node:assert/strict';
const raw = testRuntime('raw');
const path = raw + '/node_modules/@deepseek-ai/dsh-client-ui-conversation/lib/client.js';
let source = readFileSync(path,'utf8');
const policy = JSON.parse(readFileSync('app/src/main/assets/composer-enter-patch.json','utf8'));
for (const {before,after} of policy.patches) {
  assert.equal(source.split(before).length-1,1);
  source=source.replace(before,after);
}
// 0.3 的 keymap 不再用 //#endregion 截取，改用相邻函数边界直到 installDraftKeyboardDismissal。
const start=source.indexOf('function isComposingEvent('), end=source.indexOf('function installDraftKeyboardDismissal(',start);
assert.ok(start>0 && end>start);
function fixture() {
  const commands=new Map(), root=new EventTarget(); let now=100, composingRoot, menu='pass', allowed=true;
  const sent=[];
  const attributes=new Set();root.toggleAttribute=(key,value)=>value?attributes.add(key):attributes.delete(key);root.removeAttribute=key=>attributes.delete(key);
  const editor={isComposing:()=>false,update(fn,{onUpdate}){fn();onUpdate();},registerUpdateListener(){return()=>{}},registerRootListener(fn){fn(root,null);composingRoot=fn;return()=>fn(null,root)},registerCommand(id,fn){commands.set(id,fn);return()=>commands.delete(id)}};
  const handlers={arbitrate:()=>menu,canSubmit:()=>allowed,submit:accelerated=>sent.push(accelerated),dismissPopup(){},space:()=>false};
  const ctx={Date:{now:()=>now},Eu:(...disposers)=>()=>disposers.forEach(fn=>fn())};
  // 0.2.2-rc.1 bundles two more Lexical commands (tn$2/nn$2) into the same keymap.
  for(const name of ['tn$2','nn$2','sn$2','ln$2','hn$2','fn$1','an$1','cn$1','Je$2'])ctx[name]=name;
  vm.createContext(ctx);vm.runInContext(source.slice(start,end)+'\nglobalThis.install=registerComposerKeymap;',ctx);
  const dispose=ctx.install(editor,handlers);
  const enter=(properties={})=>{let prevented=0;const event=properties===null?null:{preventDefault(){prevented++},getModifierState(name){return this.modifierState?.[name]===true},...properties};const consumed=commands.get('cn$1')(event);return{consumed,prevented}};
  return{sent,enter,root,dispose,setMenu:value=>menu=value,setAllowed:value=>allowed=value,advance:ms=>now+=ms};
}
test('普通回车、Shift+Enter 与没有 keydown 的 IME 换行交给编辑器，不提交',()=>{
  const f=fixture();for(const event of [{},{shiftKey:true},null])assert.deepEqual(f.enter(event),{consumed:false,prevented:0});
  assert.deepEqual(f.sent,[]);f.dispose();
});
test('Ctrl/Cmd+Enter 保留显式快捷提交，长按不连续发送',()=>{
  const f=fixture();f.enter({ctrlKey:true});f.enter({metaKey:true});f.enter({ctrlKey:true,repeat:true});
  assert.deepEqual(f.sent,[true,true]);f.dispose();
});
test('组合输入与 keyCode 229 不触发提交，包括 Shift/快捷键',()=>{
  const f=fixture();for(const event of [{isComposing:true},{keyCode:229},{isComposing:true,ctrlKey:true},{isComposing:true,shiftKey:true}])f.enter(event);
  f.root.dispatchEvent(new Event('compositionstart'));f.enter({ctrlKey:true});
  f.root.dispatchEvent(new Event('compositionend'));f.enter({metaKey:true});
  assert.deepEqual(f.sent,[]);f.advance(11);f.enter({ctrlKey:true});assert.deepEqual(f.sent,[true]);f.dispose();
});
test('候选菜单的 Enter 仍能选中项目，Shift+Enter 不抢菜单',()=>{
  const f=fixture();f.setMenu('consumed');assert.deepEqual(f.enter(),{consumed:true,prevented:1});
  assert.deepEqual(f.enter({shiftKey:true}),{consumed:false,prevented:0});assert.deepEqual(f.sent,[]);f.dispose();
});
test('锁定输入不能由快捷键绕过，软键盘明确显示换行',()=>{
  const f=fixture();f.setAllowed(false);f.enter({ctrlKey:true});assert.deepEqual(f.sent,[]);f.dispose();
  assert.ok(source.includes('enterKeyHint:`enter`'));assert.ok(source.includes('"data-dsha-enter-mode":`newline`'));
});
test('0.3 的模块级 f 声明位于 Gn 所在的工厂作用域',()=>{
  const acorn=createRequire(raw+'/package.json')('acorn');
  const ast=acorn.parse(source,{ecmaVersion:'latest',sourceType:'script',locations:true});
  const findNode=(node,predicate)=>{
    if(!node||typeof node.type!=='string')return;
    if(predicate(node))return node;
    for(const value of Object.values(node)){
      if(Array.isArray(value)){
        for(const child of value){const found=findNode(child,predicate);if(found)return found;}
      }else if(value&&typeof value==='object'&&typeof value.type==='string'){
        const found=findNode(value,predicate);if(found)return found;
      }
    }
  };
  const factoryProperty=findNode(ast,node=>node.type==='Property'&&node.key?.name==='factory'&&node.value.type==='ArrowFunctionExpression');
  assert.ok(factoryProperty,'未找到客户端模块工厂');
  const factory=factoryProperty.value;
  const gn=findNode(factory,node=>node.type==='FunctionDeclaration'&&node.id?.name==='Gn');
  assert.ok(gn&&source.slice(gn.start,gn.end).includes('if(f&&'),'未找到使用模块级 f 的 Gn 输入处理器');
  const fDecl=factory.body.body.find(statement=>statement.type==='VariableDeclaration'&&statement.declarations.some(declarator=>declarator.id.type==='Identifier'&&declarator.id.name==='f'));
  assert.ok(fDecl,'工厂顶层缺少 f 声明');
  const declarator=fDecl.declarations.find(item=>item.id.type==='Identifier'&&item.id.name==='f');
  assert.equal(source.slice(declarator.init.start,declarator.init.end),'n&&c&&u');
});
test('Android Chrome 的输入分支使用模块级 f 同步选区，不抛 ReferenceError',()=>{
  const gnStart=source.indexOf('function Gn(t){'),gnEnd=source.indexOf('function ',gnStart+10);
  assert.ok(gnStart>0&&gnEnd>gnStart,'未截取到 Gn 处理器');
  const gn=source.slice(gnStart,gnEnd);
  const fInit=source.indexOf('f=n&&c&&u'),declStart=source.lastIndexOf('const ',fInit),declEnd=source.indexOf(';',fInit);
  assert.ok(fInit>0&&declStart>0&&declEnd>fInit,'未截取到模块级 f 声明');
  const fDecl=source.slice(declStart,declEnd+1),calls={ul:[],rl:0};
  const editor={_inputState:{},_rootElement:{}},selection={},nativeSelection={},anchor={};
  const range={anchorNode:anchor,focusNode:anchor},textNode={getType:()=>`text`,isToken:()=>false};
  const ctx={
    window:{document:{createElement(){return {}}},InputEvent:class{constructor(){}},MSStream:false},
    document:{documentMode:undefined},
    navigator:{userAgent:'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Safari/537.36',platform:'Linux armv8l'},
    _i:()=>editor,Kr:()=>selection,ur:value=>value===selection,Hn:()=>0,
    Jl:()=>nativeSelection,Il:value=>value,nc:()=>range,zs:value=>value===range.anchorNode,
    Zs:()=>textNode,Xo:value=>value===textNode,
    ul:(...args)=>calls.ul.push(args),rl:()=>{calls.rl+=1;}
  };
  vm.createContext(ctx);
  vm.runInContext(`${fDecl}\n${gn}\nglobalThis.__dshaF=f;globalThis.__dshaGn=Gn;`,ctx);
  assert.equal(ctx.__dshaF,true);
  assert.equal(ctx.__dshaGn({inputType:'insertText',data:'abc'}),true);
  assert.deepEqual(calls.ul.map(([commit,sourceEditor,text])=>[commit,sourceEditor===editor,text]),[[true,true,'abc']]);
  assert.equal(calls.rl,1);
});
