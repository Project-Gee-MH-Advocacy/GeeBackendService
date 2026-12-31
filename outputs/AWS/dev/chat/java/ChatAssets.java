import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;

/** Assemble the original DEV chat with a fixed local script and a private evidence snapshot. */
final class ChatAssets extends Dev {
    static final String PAGE = "<!doctype html><html lang=\"en-CA\"><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1,interactive-widget=resizes-content\">\n<title>Gee Agent · DEV</title><link rel=\"stylesheet\" href=\"/chat.css\"><main><h1>Project Gee</h1><button class=\"gee-launch\">Open Gee Agent <span class=\"gee-badge\"></span></button></main><script defer src=\"/chat.js\"></script></html>";
    static final String BOOT = "<!doctype html><html lang=\"en-CA\"><meta charset=utf-8><title>Project Gee · DEV</title><p>Open this private preview from the DEV launcher.</p><script src=\"/enter.js\"></script></html>";
    static final String ENTER = "const token=location.hash.slice(1);history.replaceState(null,'','/');\nif(token)fetch('/enter',{method:'POST',headers:{'X-Gee':token}}).then(r=>{if(r.ok)location.reload()})";
    static final String STYLE = "gee-banner,gee-footer{display:block;width:100%;max-width:100%;min-width:0}\ngee-banner{position:sticky;top:0;z-index:10}\n.gee-chat[open]:has(>gee-banner){display:grid;grid-template-rows:auto auto minmax(145px,1fr) auto auto;overflow:auto}\n@media(max-width:650px),(max-height:480px) and (max-width:960px){\n .gee-chat[open]>:is(gee-banner,gee-footer){display:none}\n .gee-chat[open]:has(>gee-banner){grid-template-rows:auto minmax(0,1fr) auto}\n}";
    static final String HOOK = "\n;(()=>{\n const chat=document.querySelector('dialog.gee-chat'),top=document.querySelector('gee-banner'),bottom=document.querySelector('gee-footer')\n if(!chat||!top||!bottom)return\n const sync=()=>{\n  if(chat.open){chat.prepend(top);chat.append(bottom)}\n  else{document.body.prepend(top);document.body.append(bottom)}\n }\n new MutationObserver(sync).observe(chat,{attributes:true,attributeFilter:['open']})\n sync()\n})()\n";
    static String local(String file) { return ChatSources.read(ChatSources.CHAT.resolve(file)); }

    static String frame(String tag, String css, String html) {
        String safe = html.replace("href=\"/", "referrerpolicy=\"no-referrer\" href=\"https://gabrielisntcrazy.com/");
        return "<gee-" + tag + "><template shadowrootmode=\"open\"><style>" + css +
                "</style><div class=\"pg-root\">" + safe + "</div></template></gee-" + tag + ">";
    }
    static Map<String,Object> parts() {
        Path root = ROOT.resolve("../..");
        var source = ChatSources.read(root.resolve("index.html"));
        String css = ChatSources.read(root.resolve("style.css")).split("/[*] Illustrated patient guide [*]/", 2)[0]
                .replace(":root",":host").replace("body",".pg-root").replace(".brand img",".brand .pg-shield")
                .replaceAll("url\\(data:image/svg\\+xml;base64,[A-Za-z0-9+/=]+\\)", "none");
        css += ".pg-root{display:block;min-height:0;background:none}.masthead svg{min-width:0}.pg-root>footer{margin:0}";
        require(!css.contains("url(") && !css.contains("</style") && !css.contains("@import"));
        String shield = ChatSources.read(root.resolve("Project-G.svg")).replaceFirst("<svg ", "<svg class=\"pg-shield\" ");
        String header = source.substring(source.indexOf("<header"), source.indexOf("</header>")+9)
                .replaceFirst("<img src=\"/Project-G.svg\"[^>]*>", Matcher.quoteReplacement(shield));
        String footer = source.substring(source.indexOf("<footer>"), source.indexOf("</footer>")+9)
                .replaceAll("(?s)<nav id=\"adminTools\".*?</nav>|<a id=adminlogin.*?</a>", "");
        return map("top", frame("banner",css,header), "bottom",frame("footer",css,footer), "style",STYLE);
    }
    static String page(boolean advocacy) {
        var layout = parts();
        String page = PAGE.replace("<main>", "<style>" + STYLE + "</style>" + layout.get("top") + "<main>")
                .replace("</main>", "</main>" + layout.get("bottom"));
        return advocacy ? page.replace("<html lang=\"en-CA\">", "<html lang=\"en-CA\" data-advocacy>") : page;
    }
    static String patch(String input, String key, String value) {
        int index = input.indexOf(key);
        if (index < 0 || index != input.lastIndexOf(key)) throw new IllegalStateException("DEV chat source mismatch");
        return input.replace(key, value);
    }
    static String splice(String js, String marker, String after, String replacement) {
        int start = js.indexOf(marker), end = js.indexOf(after,start);
        require(start >= 0 && end > start);
        return js.substring(0,start) + replacement + js.substring(end);
    }
    static String script(String status) {
        String js = ChatSources.read(ChatSources.BASE.resolve("chat.js"));
        Map<String,Map<String,Object>> refs;
        try { refs = ChatSources.evidence(); } catch (RuntimeException invalid) { refs = Map.of(); }
        String revision;
        try { revision = ChatSources.contract(); } catch (RuntimeException invalid) { revision = "Contract changed · topic suggestions disabled"; }
        var pins = map();
        ChatSources.PINS.forEach((k,p) -> pins.put(k,p.part()));
        var library = map();
        FictionalChat.TOPICS.forEach((k,t) -> library.put(k,t.question()));
        var data = map("parts",pins, "remaining",28800000, "library",library, "refs",refs,
                "steps",ChatSources.STEPS, "facts",ChatSources.FACTS, "topics",ChatSources.TOPICS, "revision",revision,
                "enabled",false, "status",revision.startsWith("6BEB") ? status : revision);
        js = patch(js, "Local preview · Preset replies", "DEV · Fictional examples only");
        js = patch(js, "<div class=\"gc-entry\">", "<div class=\"dev-tools\">\n    <button type=\"button\" id=\"guide\">Guide me</button>\n    <button type=\"button\" id=\"sonnet\">Sonnet</button>\n    <button type=\"button\" id=\"voice\">Voice input</button>\n    <button type=\"button\" id=\"draft\">Draft a complaint</button>\n    <button type=\"button\" id=\"info\" aria-label=\"About this DEV chat\">About</button></div>\n    <div class=\"gc-entry\">");
        if (js.contains("   if(key==='bug'){")) js = splice(js, "   if(key==='bug'){", "   if(blocked)response.classList.add", "");
        js = patch(js, " const normal=", " topics.bug=['Gee, report a bug','Email is disabled in this fictional workspace.',home];topics.complaint=['Draft a complaint','',home]\n const normal=");
        js = patch(js, "  if(known.has(t))", "  if(/^(complaint|make a complaint|write a complaint|help me (file|write) a complaint)$/.test(t))return 'complaint'\n  if(known.has(t))");
        js = patch(js, " function add(text,user=false,sources=[]){", " const dev=" + Json.stringify(data) + "\n" +
                local("features.js") + "\n" + local("guidance.js") + "\n" + local("advocacy.js") +
                "\n function add(text,user=false,sources=[],key=\"\"){");
        js = splice(js, "  if(sources.length){", "  if(!user)readControl", "  if(!user&&Object.hasOwn(dev.topics,key))text=sourced(card,key)\n  if(!user&&key==='sources'){\n   text='Here is the supporting material for '+labels[focusTopic].toLowerCase()+'.'\n   card.querySelector('p').textContent=text\n   for(const fact of dev.topics[focusTopic][1]){\n    const detail=citation(topicFor(fact))\n    detail.open=true\n    card.append(detail)\n   }\n  }\n  if(!user)answerConfidence(card,text,key)\n");
        js = patch(js, "  const approved=!['private','unknown','urgent'].includes(key)", "  const approved=!['private','unknown','urgent','uncertain','clarify','unsupported'].includes(key)");
        js = patch(js, "  const message=suggestion?topics[key][0]:approved?input.value.trim():''", "  const message=approved?topics[key][0]:''");
        js = patch(js, "  const approved=", "  if(key==='complaint'){\n   if(!suggestion)input.value=''\n   startDraft()\n   return\n  }\n  const approved=");
        js = patch(js, "const response=add(text,false,sources)", "const response=add(text,false,sources,key)");
        js = patch(js, " function reset(){", " function reset(){\n  closeTool();focusTopic=null;clearTimeout(sessionTimer)");
        js = patch(js, "  const key=suggestion||resolve(input.value)", "  closeTool();expireLater()\n  const key=decide(suggestion)");
        js = patch(js, "  let text=reply", "  let text=key==='identity'?'I’m Gee, a guided DEV chat. My replies use prepared text. '+dev.status+'.':reply");
        js = patch(js, "  reset()\n  dialog.classList.add('gc-start')", "  reset()\n  expireLater()\n  dialog.classList.add('gc-start')");
        js = patch(js, "   const following=", "   if(key==='practice'&&focusTopic)text='Try saying “'+dev.steps[focusTopic][0]+'”'\n   const following=");
        js = patch(js, "   ready(next)", "   ready(focusTopic?[nextStep[focusTopic],'sources',focusTopic==='advisor'?'hearing':'practice']:next)");
        js = patch(js, "  try{localStorage.setItem(setting,button.dataset.size)}catch{}", "");
        js = patch(js, "  try{localStorage.setItem('gee.readVoice',preferred)}catch{}", "");
        js = patch(js, " try{preferred=localStorage.getItem('gee.readVoice')||''}catch{}", "");
        js = patch(js, " try{preference=localStorage.getItem(setting)}catch{}", "");
        js = patch(js, " function open(){begin();", " function open(){if(Date.now()>=expiresAt)return expireLater();begin();");
        js = patch(js, "  if(busy||(!suggestion&&!input.value.trim()))return", "  if(Date.now()>=expiresAt)return expireLater()\n  if(busy||(!suggestion&&!input.value.trim()))return");
        js = patch(js, "   utterance.rate=.90", "   utterance.rate=Number(speed.value)");
        js = patch(js, "  for(const key of [...new Set(keys)].slice(0,3)){", "  get('#guide').disabled=false\n  for(const key of [...new Set(keys)].slice(0,3)){");
        js = patch(js, "  busy=true;update();choices.replaceChildren()", "  busy=true;get('#guide').disabled=true;update();choices.replaceChildren()");
        return js + "\nmountGeeChat(document.body,document.querySelector('.gee-launch'))()" + HOOK;
    }
    static String css() {
        return ChatSources.read(ChatSources.BASE.resolve("chat.css")) + local("features.css") + local("advocacy.css");
    }
    public static void main(String[] args) {
        if (args.length == 0) System.out.println(Json.stringify(parts()));
        else if (Arrays.equals(args, new String[]{"--script"})) System.out.println(script("AI off · Prepared replies"));
        else throw new IllegalArgumentException();
    }
}
