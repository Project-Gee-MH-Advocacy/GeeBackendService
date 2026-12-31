import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Assemble the DEV browser script from the synthetic preset and the actual DEV user interface. */
final class GuideFixture {
    private static String patch(String source, String before, String after) {
        if (source.indexOf(before) < 0 || source.indexOf(before) != source.lastIndexOf(before)) {
            throw new IllegalArgumentException("Unexpected DEV script structure");
        }
        return source.replace(before, after);
    }

    private static String replaceSection(String source, String start, String end, String replacement) {
        int from = source.indexOf(start);
        int until = source.indexOf(end, from);
        if (from < 0 || until < 0) throw new IllegalArgumentException("Missing DEV section");
        return source.substring(0, from) + replacement + source.substring(until);
    }

    static String script(Path here) throws IOException {
        Path chat = here.resolve("../../AWS/dev/chat");
        var fixture = (Map<?,?>) Json.parse(Files.readString(here.resolve("fixture.json")));
        String js = (String) fixture.get("preset");
        js = js.substring(0, js.indexOf("mountGeeChat(document.body"));
        String data = Files.readString(here.resolve("guide-data.json")).strip();
        var config = (Map<?,?>) Json.parse(data);
        if (!Boolean.FALSE.equals(config.get("enabled")) || !"Synthetic".equals(config.get("revision"))
                || data.contains("mailto:") || !data.contains("example.invalid")) {
            throw new IllegalArgumentException("Expected only fictional references");
        }
        String features = Files.readString(chat.resolve("features.js")) + "\n" + Files.readString(chat.resolve("guidance.js"))
            + "\n" + Files.readString(chat.resolve("advocacy.js"));
        js = patch(js, "Local preview · Preset replies",
            "DEV · Fictional examples only");
        js = patch(js, "<div class=\"gc-entry\">",
            "<div class=\"dev-tools\">\n    <button type=\"button\" id=\"guide\">Guide me</button>\n    <button type=\"button\" id=\"sonnet\">Sonnet</button>\n    <button type=\"button\" id=\"voice\">Voice input</button>\n    <button type=\"button\" id=\"draft\">Draft a complaint</button>\n    <button type=\"button\" id=\"info\" aria-label=\"About this DEV chat\">About</button></div>\n    <div class=\"gc-entry\">");
        if (js.contains("   if(key==='bug'){")) js = replaceSection(js, "   if(key==='bug'){", "   if(blocked)response.classList.add", "");
        js = patch(js, " const normal=",
            " topics.bug=['Gee, report a bug','Email is disabled in this fictional workspace.',home];topics.complaint=['Draft a complaint','',home]\n const normal=");
        js = patch(js, "  if(known.has(t))",
            "  if(/^(complaint|make a complaint|write a complaint|help me (file|write) a complaint)$/.test(t))return 'complaint'\n  if(known.has(t))");
        js = patch(js, " function add(text,user=false,sources=[]){",
            " const dev=" + data + "\n" + features + "\n function add(text,user=false,sources=[],key=\"\"){");
        js = replaceSection(js, "  if(sources.length){", "  if(!user)readControl", "  if(!user&&Object.hasOwn(dev.topics,key))text=sourced(card,key)\n  if(!user&&key==='sources'){\n   text='Here is the supporting material for '+labels[focusTopic].toLowerCase()+'.'\n   card.querySelector('p').textContent=text\n   for(const fact of dev.topics[focusTopic][1]){\n    const detail=citation(topicFor(fact))\n    detail.open=true\n    card.append(detail)\n   }\n  }\n  if(!user)answerConfidence(card,text,key)\n");
        js = patch(js, "  const approved=!['private','unknown','urgent'].includes(key)",
            "  const approved=!['private','unknown','urgent','uncertain','clarify','unsupported'].includes(key)");
        js = patch(js, "  const message=suggestion?topics[key][0]:approved?input.value.trim():''",
            "  const message=approved?topics[key][0]:''");
        js = patch(js, "  const approved=",
            "  if(key==='complaint'){\n   if(!suggestion)input.value=''\n   startDraft()\n   return\n  }\n  const approved=");
        js = patch(js, "const response=add(text,false,sources)",
            "const response=add(text,false,sources,key)");
        js = patch(js, " function reset(){",
            " function reset(){\n  closeTool();focusTopic=null;clearTimeout(sessionTimer)");
        js = patch(js, "  const key=suggestion||resolve(input.value)",
            "  closeTool();expireLater()\n  const key=decide(suggestion)");
        js = patch(js, "  let text=reply",
            "  let text=key==='identity'?'I’m Gee, a guided DEV chat. My replies use prepared text. '+dev.status+'.':reply");
        js = patch(js, "  reset()\n  dialog.classList.add('gc-start')",
            "  reset()\n  expireLater()\n  dialog.classList.add('gc-start')");
        js = patch(js, "   const following=",
            "   if(key==='practice'&&focusTopic)text='Try saying “'+dev.steps[focusTopic][0]+'”'\n   const following=");
        js = patch(js, "   ready(next)",
            "   ready(focusTopic?[nextStep[focusTopic],'sources',focusTopic==='advisor'?'hearing':'practice']:next)");
        js = patch(js, "  try{localStorage.setItem(setting,button.dataset.size)}catch{}",
            "");
        js = patch(js, "  try{localStorage.setItem('gee.readVoice',preferred)}catch{}",
            "");
        js = patch(js, " try{preferred=localStorage.getItem('gee.readVoice')||''}catch{}",
            "");
        js = patch(js, " try{preference=localStorage.getItem(setting)}catch{}",
            "");
        js = patch(js, " function open(){begin();",
            " function open(){if(Date.now()>=expiresAt)return expireLater();begin();");
        js = patch(js, "  if(busy||(!suggestion&&!input.value.trim()))return",
            "  if(Date.now()>=expiresAt)return expireLater()\n  if(busy||(!suggestion&&!input.value.trim()))return");
        js = patch(js, "   utterance.rate=.90",
            "   utterance.rate=Number(speed.value)");
        js = patch(js, "  for(const key of [...new Set(keys)].slice(0,3)){",
            "  get('#guide').disabled=false\n  for(const key of [...new Set(keys)].slice(0,3)){");
        js = patch(js, "  busy=true;update();choices.replaceChildren()",
            "  busy=true;get('#guide').disabled=true;update();choices.replaceChildren()");
        js += "\nmountGeeChat(document.body,document.querySelector('.gee-launch'))()" + "\n;(()=>{\n const chat=document.querySelector('dialog.gee-chat'),top=document.querySelector('gee-banner'),bottom=document.querySelector('gee-footer')\n if(!chat||!top||!bottom)return\n const sync=()=>{\n  if(chat.open){chat.prepend(top);chat.append(bottom)}\n  else{document.body.prepend(top);document.body.append(bottom)}\n }\n new MutationObserver(sync).observe(chat,{attributes:true,attributeFilter:['open']})\n sync()\n})()\n";
        if (!js.contains("example.invalid") || js.contains("mailto:")) throw new IllegalArgumentException("Invalid fixture");
        return js;
    }

    public static void main(String[] args) throws IOException {
        System.out.println(script(Path.of(System.getProperty("gee.tests"))));
    }
}
