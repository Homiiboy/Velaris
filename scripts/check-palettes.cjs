const assert=require('node:assert/strict');
const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm');
const root=path.resolve(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');
const brand=require('../packages/velaris-design/brand.json');
const prototype=read('design-lab/5.0/tokens.css');
function lum(hex){const rgb=hex.match(/[a-f0-9]{2}/gi).map(n=>parseInt(n,16)/255).map(v=>v<=.04045?v/12.92:((v+.055)/1.055)**2.4);return rgb[0]*.2126+rgb[1]*.7152+rgb[2]*.0722}
function ratio(a,b){const x=lum(a),y=lum(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05)}
const map={background:'background',surface:'surface',surfaceAlt:'surface-raised',text:'text-primary',muted:'text-secondary',accent:'accent',onAccent:'on-accent'};
for(const [id,p] of Object.entries(brand.palettes)){
 const rule=prototype.match(new RegExp('\\[data-palette="'+id+'"\\]\\{([^}]+)\\}'))[1];
 for(const [key,css] of Object.entries(map))assert(rule.includes('--'+css+':'+p[key]+';'),id+' differs from approved prototype: '+key);
 for(const [a,b] of [['text','background'],['muted','background'],['muted','surfaceAlt'],['accent','surfaceAlt'],['onAccent','accent']])assert(ratio(p[a],p[b])>=4.5,id+': contrast '+a+'/'+b);
}
const saved=new Map(), properties={};
function boot(){
 const document={documentElement:{dataset:{},style:{setProperty:(name,value)=>properties[name]=value}},querySelector:()=>null};
 const window={};const localStorage={getItem:k=>saved.get(k)||null,setItem:(k,v)=>saved.set(k,v)};
 const context=vm.createContext({window,document,localStorage});
 vm.runInContext(read('apps/web/palette-data.js'),context);vm.runInContext(read('apps/web/appearance.js'),context);
 return {appearance:window.VelarisAppearance,document};
}
let {appearance,document}=boot();
assert.equal(appearance.prefs.palette,'polar');
for(const [id,p] of Object.entries(brand.palettes)){
 appearance.update({palette:id,accent:'auto'});
 assert.equal(document.documentElement.dataset.palette,id);
 assert.equal(properties['--background'],p.background);
 assert.equal(properties['--accent'],p.accent);
}
appearance.update({palette:'prime',accent:'jade'});assert.equal(properties['--accent'],brand.accentOptions.jade.color);
appearance.update({oled:true});assert.equal(properties['--background'],'#000000');
({appearance}=boot());assert.equal(appearance.prefs.palette,'prime');assert.equal(appearance.prefs.accent,'jade');assert.equal(appearance.prefs.oled,true);
appearance.update({palette:'__proto__',accent:'constructor',oled:false});assert.equal(appearance.prefs.palette,'polar');assert.equal(appearance.prefs.accent,'auto');
for(const f of ['palette-data.js','appearance.js','cinema.css']){
 for(const file of ['apps/web/index.html','apps/web/sw.js','apps/web/Dockerfile'])assert(read(file).includes(f),file+' does not include '+f);
}
console.log('All 5 exact prototype palettes, contrast, persisted selection, OLED, accent and deployment files validated.');
