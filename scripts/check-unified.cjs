const fs=require('node:fs');
const path=require('node:path');
const crypto=require('node:crypto');
const root=path.resolve(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p));
const text=p=>read(p).toString('utf8');
const brand=JSON.parse(text('packages/velaris-design/brand.json'));
const pairs=require('./asset-map.json');
const errors=[];
const check=(condition,message)=>{if(!condition)errors.push(message)};
check(brand.name==='VELARIS','Brand name mismatch');
check(brand.profiles.maxProfiles===5,'Profile limit must match on mobile and TV');
check(brand.avatars.length===4,'Expected four shared avatars');
check(['home','movies','series','anime','animeMovies','collections','animation','cartoons'].every(k=>!!brand.navigation[k]),'Missing shared navigation labels');
check(brand.defaultServerUrl==='http://192.168.254.74:8097','Unexpected Jellyfin default server address');
const tvDesign=text('apps/tv/app/src/main/java/com/novarion/velaristv/VelarisDesign.kt');
check(tvDesign.includes('config.optString("defaultServerUrl","'+brand.defaultServerUrl+'")'),
  'TV Jellyfin fallback differs from shared default');
const ordered=brand.navigationOrder.filter(k=>k!=='home').map(k=>brand.navigation[k]);
check(ordered.length===7 && ordered.join('|')===[...ordered].sort((a,b)=>a.localeCompare(b,'de')).join('|'),'Categories must stay alphabetically ordered');
const sum=file=>crypto.createHash('sha256').update(read(file)).digest('hex');
for(const [source,target] of pairs){
  try{check(sum(source)===sum(target),'Asset differs: '+source+' -> '+target)}
  catch(e){errors.push('Asset missing: '+source+' -> '+target)}
}
check(text('apps/mobile/src/theme.ts').includes('velaris-design/brand.json'),'Mobile is not connected to the brand contract');
check(text('apps/tv/app/build.gradle.kts').includes('packages/velaris-design'),'TV does not package shared brand JSON');
check(text('apps/tv/app/src/main/java/com/novarion/velaristv/MainActivity.kt').includes('saveJellyfinProfile'),'TV profiles are not Jellyfin-backed');
check(text('apps/mobile/src/services/session.ts').includes('profileLimit'),'Mobile profile limit is not shared');

// Design parity: two visual families, one shared category order and palette.
const mobileLayout=brand.layouts.mobile;
const desktopLayout=brand.layouts.tvDesktop;
check(mobileLayout?.bottomTabs?.join('|')==='home|categories|favorites|profile','Native/PWA bottom-tab contract changed');
check(mobileLayout?.categoryOrder?.join('|')===desktopLayout?.categoryOrder?.join('|'),'Mobile and TV category orders differ');
check(brand.navigation.favorites==='Meine Liste','Shared My List category missing');
const webMain=text('apps/web/main.js');
const webStyles=text('apps/web/style.css');
const mobileHeader=text('apps/mobile/src/components/VelarisHeader.tsx');
const mobileCategories=text('apps/mobile/app/(tabs)/categories.tsx');
const mobileTabs=text('apps/mobile/app/(tabs)/_layout.tsx');
const mobileHome=text('apps/mobile/app/(tabs)/home.tsx');
const tvMain=text('apps/tv/app/src/main/java/com/novarion/velaristv/MainActivity.kt');
const tvPlayer=text('apps/tv/app/src/main/java/com/novarion/velaristv/PlayerActivity.kt');
const tvTransport=text('apps/tv/app/src/main/java/com/novarion/velaristv/TvTransportPolicy.kt');
check(/TIMELINE_STEP_MS\s*=\s*1_000L/.test(tvTransport) &&
  tvPlayer.includes('bar.setKeyTimeIncrement(TvTransportPolicy.TIMELINE_STEP_MS)') &&
  tvPlayer.includes('playPause.nextFocusDownId = bar.id') &&
  tvPlayer.includes('bar.nextFocusUpId = playPause.id'),
  'TV focused timeline must allow 1-second D-pad scrubbing');
check(/JUMP_STEP_MS\s*=\s*15_000L/.test(tvTransport) &&
  tvPlayer.includes('.setSeekBackIncrementMs(TvTransportPolicy.JUMP_STEP_MS)') &&
  tvPlayer.includes('.setSeekForwardIncrementMs(TvTransportPolicy.JUMP_STEP_MS)') &&
  tvPlayer.includes('setShowRewindButton(true)') && tvPlayer.includes('setShowFastForwardButton(true)'),
  'TV must offer symmetrical 15-second native playback jumps');

check(webMain.includes("const VELARIS_MOBILE_TABS=['home','categories','favorites','profile']"),'PWA four bottom tabs do not match Expo');
check(webMain.includes('VELARIS_CATEGORIES') && webMain.includes('function openMobileCategories()'), 'PWA category modal missing');
check(webStyles.includes('.shell>.mobile-navigation') && webStyles.includes('.shell>.top .desktop-navigation'), 'PWA/desktop responsive navigation CSS missing');
check(mobileCategories.includes("key:'favorites',href:'/favorites'") && mobileTabs.includes('name="my-list"'), 'Native My List navigation missing');
check(mobileTabs.includes('name="categories"') && !mobileHeader.includes('categoryTrigger') && !mobileHeader.includes('categoriesOpen'), 'Native categories must use bottom navigation only');
check(text('apps/mobile/app/favorites.tsx').includes('getFavorites(session)'), 'Native My List route missing');
check(mobileHome.includes("alignItems: 'flex-start', width:'100%'"),'Mobile hero must align with PWA');
// Glass playback buttons must not inherit the dark solid-accent text token.
const cinemaStyles=text('apps/web/cinema.css');
check(/\.shell \.hero-copy \.actions button\[data-hero-action="play"\],\s*\.shell \.detail-actions button\.detail-play\s*\{\s*color:\s*#fff\s*!important\s*\}/i.test(cinemaStyles),
  'Web/PWA glass playback buttons must use white text');
const mobileDetails=text('apps/mobile/app/details/[id].tsx');
for(const [screen,source] of [['hero',mobileHome],['details',mobileDetails]]){
  check(/playText\s*:\s*\{[^}]*color:\s*['"]#FFFFFF['"]/i.test(source) &&
    /<PlayGlyph\b[^>]*color="#FFFFFF"/i.test(source),
    'Smartphone '+screen+' playback label and icon must be white');
}

const navStart=tvMain.indexOf('val destinations=listOf<Pair<String,()->Unit>>(');
const navEnd=tvMain.indexOf('val box=LinearLayout',navStart);
const tvNavSection=navStart>=0 && navEnd>navStart ? tvMain.slice(navStart,navEnd) : '';
check(tvNavSection.includes('"Meine Liste" to {showFavorites()}'), 'TV My List navigation missing');
const categoryOrder=desktopLayout.categoryOrder;
for(const key of categoryOrder){
 check(brand.categoryAccents[key], 'Missing category accent: '+key);
}
const nativeOrder=['home','movies','series','anime','animeMovies','animation','cartoons','favorites','collections'];
const mobilePositions=nativeOrder.map(key=>mobileCategories.indexOf("key:'"+key+"'"));
check(mobilePositions.every(x=>x>=0)&&mobilePositions.every((x,i)=>i===0||x>mobilePositions[i-1]),'Native mobile category order differs from design contract');
const tvKeys=[...tvNavSection.matchAll(/VelarisDesign\.navigation\("([^"]+)"/g)].map(m=>m[1]);
if(tvNavSection.includes('"Meine Liste" to {showFavorites()}')) {
  const collectionIndex=tvKeys.indexOf('collections');
  if(collectionIndex>=0)tvKeys.splice(collectionIndex,0,'favorites');
}
check(tvKeys.join('|')===brand.layouts.tvDesktop.categoryOrder.join('|'),
  'TV navigation differs from desktop category order');

// UI-Pass 6: source-level guardrails for TV/Web responsive design.
const webIndex=text('apps/web/index.html');
const tvWebOrder=brand.layouts.tvDesktop.categoryOrder;
check(tvWebOrder.join('|')==='home|movies|series|anime|animeMovies|animation|cartoons|favorites|collections',
  'TV/Web category order differs from agreed design');
check(webMain.includes('function desktopNav()') && webMain.includes("'+desktopNav()+'<div class=\"top-actions\">"),
  'Desktop category tabs are not in the unified header');
check(tvMain.includes('VelarisDesign.applyWordmark(this)') && tvDesign.includes('LinearGradient'),
  'TV wordmark must use the shared spectrum');
check(brand.defaultPalette==='polar' && Object.keys(brand.palettes).join('|')==='polar|netflix|prime|paramount|hbo',
  'Velaris 5.0 palette presets missing or reordered');
check(text('apps/web/cinema.css').includes('width:224px') && webIndex.includes('cinema.css'), 'Desktop Cinema sidebar missing');
check(tvMain.includes('val screenWidthDp=resources.configuration.screenWidthDp') &&
  tvMain.includes('TvLayoutPolicy.normalRailCardWidth(screenWidthDp)') && text('apps/tv/app/src/main/java/com/novarion/velaristv/TvReleasePolicy.kt').includes('width-80-108'),
  'TV normal home rows must account for arrow and padding widths');
check(!tvMain.includes('if(focused)v.bringToFront()'),
  'TV focus must not reorder cards and disrupt D-pad navigation');
check(webStyles.includes('.shell .rows .media-section>.rail>.poster') &&
  webStyles.includes('calc((100% - 3 * var(--desktop-rail-gap)) / 4)'),
  'Desktop standard row must target four posters');
check(/function\s+resumeCard\s*\(\s*item\s*(?:,|\))/.test(webMain) &&
  webStyles.includes('.resume-art') && /\.resume-art\s*\{[^}]*aspect-ratio\s*:\s*16\s*\/\s*9\b/.test(webStyles),
  'Desktop Continue Watching must use landscape cards');
check(webStyles.includes('@media(max-width:849px){.resume-pair'),
  'Mobile PWA resume layout must be preserved');
check(webStyles.includes('.shell .details-screen .detail-hero{height:500px'),
  'Desktop detail hero height changed');
check(webStyles.includes('@media(prefers-reduced-motion:reduce)'),
  'Reduced-motion support missing');
const webCssVersion=webIndex.match(new RegExp('style[.]css[?]v=([0-9]+)'))?.[1];
const webJsVersion=webIndex.match(new RegExp('main[.]js[?]v=([0-9]+)'))?.[1];
check(Boolean(webCssVersion) && webCssVersion===webJsVersion,'Desktop assets use different cache-busting revisions');

if(errors.length){console.error(errors.join('\n'));process.exit(1)}
console.log('Velaris unified contract and '+pairs.length+' asset mappings validated.');
