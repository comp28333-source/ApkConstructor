package com.blik.apkconstructor

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object VisualBlockComposer {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun parseBlocks(rawJson: String): List<VisualBlock> = try {
        if (rawJson.isBlank()) emptyList() else json.decodeFromString(rawJson)
    } catch (_: Exception) {
        emptyList()
    }

    fun encodeBlocks(blocks: List<VisualBlock>): String = json.encodeToString(blocks)

    private fun esc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    fun compileToHtml(title: String, bgColorHex: String, blocks: List<VisualBlock>): String {
        val bg = ProjectGenerator.sanitizeHexColor(bgColorHex)
        val bodyHtml = StringBuilder()
        for ((i, b) in blocks.withIndex()) {
            val col = ProjectGenerator.sanitizeHexColor(b.colorHex)
            val safeId = "blk_$i"
            when (b.type) {
                "header" -> bodyHtml.append("<div class=\"card\"><h1 style=\"color:$col\">${esc(b.title)}</h1><p>${esc(b.body)}</p></div>\n")
                "text" -> bodyHtml.append("<div class=\"card\"><h3 style=\"color:$col;margin-bottom:6px;\">${esc(b.title)}</h3><p>${esc(b.body)}</p></div>\n")
                "counter" -> {
                    val key = esc(b.body.ifBlank { safeId })
                    bodyHtml.append("<div class=\"card\"><button style=\"background:$col\" onclick=\"blkInc('$safeId','$key')\">${esc(b.title)}: <span id=\"$safeId\">0</span></button><script>(function(){var s=(window.SharedState?window.SharedState.get('$key'):null)||{c:0};document.getElementById('$safeId').textContent=s.c;})();</script></div>\n")
                }
                "input" -> {
                    val key = esc(b.id)
                    bodyHtml.append("<div class=\"card\"><label style=\"display:block;font-size:13px;color:#94A3B8;margin-bottom:6px;\">${esc(b.title)}</label><input id=\"$safeId\" placeholder=\"${esc(b.body)}\" oninput=\"if(window.SharedState)window.SharedState.set('$key',{v:this.value})\" /><script>(function(){var s=window.SharedState?window.SharedState.get('$key'):null;if(s&&s.v)document.getElementById('$safeId').value=s.v;})();</script></div>\n")
                }
                "fetch" -> {
                    val url = esc(b.body.ifBlank { "https://api.github.com/zen" })
                    bodyHtml.append("<div class=\"card\"><button style=\"background:$col\" onclick=\"blkFetch('$safeId','$url')\">${esc(b.title)}</button><pre id=\"$safeId\">Ожидание...</pre></div>\n")
                }
                "file" -> bodyHtml.append("<div class=\"card\"><h3 style=\"color:$col;margin-bottom:8px;\">${esc(b.title)}</h3><input type=\"file\" onchange=\"if(this.files[0]&&window.AndroidBridge)window.AndroidBridge.showToast('Выбран: '+this.files[0].name)\" /></div>\n")
                else -> {
                    val msg = esc(b.body.ifBlank { b.title })
                    val onClick = when (b.action) {
                        "share" -> "if(window.AndroidBridge)window.AndroidBridge.shareText('${esc(b.title)}','$msg')"
                        "open_url" -> "if(window.AndroidBridge)window.AndroidBridge.openExternal('$msg');else window.open('$msg','_blank')"
                        else -> "if(window.AndroidBridge){window.AndroidBridge.vibrate(40);window.AndroidBridge.showToast('$msg');}else alert('$msg')"
                    }
                    bodyHtml.append("<button style=\"background:$col\" onclick=\"$onClick\">${esc(b.title)}</button>\n")
                }
            }
        }
        return """<!DOCTYPE html>
<html lang="ru"><head><meta charset="UTF-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=1.0,user-scalable=no"/>
<title>${esc(title)}</title>
<style>*{box-sizing:border-box;margin:0;padding:0;}html,body{width:100%;min-height:100%;background:$bg;color:#EEF2F7;font-family:system-ui,sans-serif;}
.wrap{padding:16px;display:flex;flex-direction:column;gap:12px;}.card{background:#222834;border:1px solid #30394A;border-radius:14px;padding:14px;}
h1{font-size:21px;margin-bottom:6px;}p{font-size:14px;color:#94A3B8;line-height:1.45;}
button{width:100%;padding:13px;border:none;border-radius:12px;font-size:15px;font-weight:700;color:#0B1120;}
input{width:100%;padding:11px;border-radius:10px;border:1px solid #334155;background:#0F172A;color:#F8FAFC;font-size:14px;}
pre{margin-top:10px;padding:10px;border-radius:10px;background:#0F172A;color:#A7F3D0;font-size:12px;white-space:pre-wrap;}</style></head>
<body><div class="wrap">
$bodyHtml
</div><script>
function blkInc(id,k){var s=(window.SharedState?window.SharedState.get(k):null)||{c:0};s.c=(s.c||0)+1;if(window.SharedState)window.SharedState.set(k,s);document.getElementById(id).textContent=s.c;if(window.AndroidBridge)window.AndroidBridge.vibrate(30);}
function blkFetch(id,u){var el=document.getElementById(id);el.textContent='Загрузка...';if(window.AndroidBridge){var r=JSON.parse(window.AndroidBridge.httpFetch(u,'GET','{}',null));el.textContent='HTTP '+r.status+':\n'+r.body;}else{fetch(u).then(function(x){return x.text();}).then(function(t){el.textContent=t;}).catch(function(e){el.textContent='ERR: '+e;});}}
</script></body></html>"""
    }
}
