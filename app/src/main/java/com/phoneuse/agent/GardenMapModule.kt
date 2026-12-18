package com.phoneuse.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.phoneuse.model.ToolSpec
import com.phoneuse.risk.RiskCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * Experimental read-only garden mapping. Captures only the identified game, through the existing
 * screenshot permission/secure-screen checks. All frames stay in app-private storage; preview is
 * offered to the chosen model only on explicit tool use. No game actions, taps or purchases here.
 */
internal class GardenMapModule(
    context: Context,
    private val gate: UserGate,
    private val capture: suspend () -> ToolResult,
    private val permitted: () -> Boolean,
) : ToolModule {
    private val root = File(context.filesDir, "garden_scan_v1")
    private var accepted = false
    override val specs = listOf(
        ToolSpec(
            "garden_map",
            "Experimental Last Beacon garden survey. Only when requested by the user. Capture records a fixed-zoom game frame and matches it against the previous accepted frame; use short overlapping swipes between captures, keeping one zoom. Capture rejects uncertain motion. Preview returns an accumulated map, NOT a live touch target; call screenshot again before interacting. Status gives saved positions. Reset clears the survey only after confirmation. Cyan water is possible garden; dark water is outside, but verify all four corners and never assume unobserved cells are buildable.",
            schema(required=listOf("action"), props=mapOf("action" to enumProp("Survey operation",listOf("capture","preview","status","reset")))),
        ),
    )
    private data class Tile(val x:Int,val y:Int,val w:Int,val h:Int,val name:String)
    private fun load(): List<Tile> = File(root,"tiles.tsv").takeIf { it.isFile }?.readLines()?.mapNotNull {
        val p=it.split('\t')
        if(p.size!=5 || !p[4].matches(Regex("frame_[0-9]+[.]jpg"))) null
        else runCatching { Tile(p[0].toInt(),p[1].toInt(),p[2].toInt(),p[3].toInt(),p[4]) }.getOrNull()
    } ?: emptyList()
    private fun save(tiles:List<Tile>) {
        val temp=File(root,"tiles.tmp")
        temp.writeText(tiles.joinToString("\n") { "${it.x}\t${it.y}\t${it.w}\t${it.h}\t${it.name}" })
        check(temp.renameTo(File(root,"tiles.tsv"))) { "could not save survey" }
    }
    private fun result(text:String, image:ByteArray?=null) = ToolResult(text,null,image,null,fact=ActionFact.Returned)
    private fun fail(text:String) = ToolResult("ERROR: $text",null,null,null,fact=ActionFact.Failed)

    override suspend fun run(name:String,args:JsonObject,context:ToolContext):ToolResult {
        if (!permitted()) return fail("Only a user-requested garden mapping run may use this tool.")
        val action=args.requireStr("action")
        if (action !in listOf("capture","preview","status","reset")) return fail("unknown survey operation")
        if (!accepted) {
            if (!gate.confirm(RiskCategory.CHANGE,"Allow this garden survey to save Last Beacon screenshots privately and show a map preview to your configured AI?")) return fail("survey permission declined")
            accepted=true
        }
        if(action=="reset" && !gate.confirm(RiskCategory.CHANGE,"Clear saved garden survey images? This does not change the game.")) return fail("reset declined")
        return lock.withLock {
            when(action) {
                "reset" -> withContext(Dispatchers.IO) { root.deleteRecursively(); result("Survey cleared. No game objects changed.") }
                "status" -> withContext(Dispatchers.IO) { result(summary(load())) }
                "preview" -> withContext(Dispatchers.IO) { preview(load()) }
                else -> {
                    if (context.screen?.packageName !in GAME_PACKAGES) return@withLock fail("Open Last Beacon garden and inspect the current game screen first.")
                    val observed=capture()
                    if(observed.screen?.packageName !in GAME_PACKAGES || observed.screenshot==null) return@withLock fail("No authorized game screenshot; nothing saved.")
                    withContext(Dispatchers.IO) { add(observed.screenshot) }
                }
            }
        }
    }

    private fun scaled(bytes:ByteArray):Bitmap? {
        val raw=BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: return null
        val scale=240.0/maxOf(raw.width,raw.height)
        val image=Bitmap.createScaledBitmap(raw,(raw.width*scale).roundToInt().coerceAtLeast(1),(raw.height*scale).roundToInt().coerceAtLeast(1),true)
        if(raw!==image) raw.recycle()
        return image
    }
    private fun frame(b:Bitmap):GardenRegistration.Frame {
        val px=IntArray(b.width*b.height)
        b.getPixels(px,0,b.width,0,0,b.width,b.height)
        return GardenRegistration.Frame(b.width,b.height,px)
    }
    private fun add(bytes:ByteArray):ToolResult {
        root.mkdirs()
        val tiles=load()
        if(tiles.size>=80) return fail("80 frames reached; view the map or reset. No frame was stored.")
        val bitmap=scaled(bytes) ?: return fail("Screenshot could not be decoded.")
        try {
            val prev=tiles.lastOrNull()
            val current=frame(bitmap)
            var x=0; var y=0
            if(prev!=null) {
                if(prev.w!=bitmap.width || prev.h!=bitmap.height) return fail("Keep orientation and zoom fixed. Restart survey if needed.")
                val before=BitmapFactory.decodeFile(File(root,prev.name).absolutePath) ?: return fail("Previous frame unavailable.")
                val match=try { GardenRegistration.match(frame(before),current) } finally { before.recycle() }
                if(match==null) return fail("Uncertain overlap. No position recorded. Move back toward the previous accepted landmark, use a smaller swipe, wait for motion to stop, then capture.")
                if(kotlin.math.abs(match.dx)<3 && kotlin.math.abs(match.dy)<3) return result("No substantial motion detected. ${summary(tiles)}")
                x=prev.x+match.dx; y=prev.y+match.dy
            }
            val file="frame_${tiles.size}.jpg"
            File(root,file).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,92,it)) }
            val all=tiles+Tile(x,y,bitmap.width,bitmap.height,file)
            save(all)
            return result("Accepted frame ${all.size} at survey coordinates ($x,$y). ${summary(all)} Coordinates are relative image pixels, not build cells. Inspect preview before declaring any boundary.")
        } finally { bitmap.recycle() }
    }
    private fun summary(tiles:List<Tile>):String {
        if(tiles.isEmpty()) return "No accepted frames. Open garden, keep zoom fixed and capture first frame."
        return "${tiles.size} frames; current (${tiles.last().x},${tiles.last().y}); surveyed extent x=${tiles.minOf{it.x}}..${tiles.maxOf{it.x+it.w}}, y=${tiles.minOf{it.y}}..${tiles.maxOf{it.y+it.h}}. Four corners are NOT automatically verified."
    }
    private fun preview(tiles:List<Tile>):ToolResult {
        if(tiles.isEmpty()) return result(summary(tiles))
        val left=tiles.minOf{it.x}; val top=tiles.minOf{it.y}
        val width=tiles.maxOf{it.x+it.w}-left; val height=tiles.maxOf{it.y+it.h}-top
        val s=minOf(1.0,1200.0/maxOf(width,height))
        val map=Bitmap.createBitmap((width*s).roundToInt().coerceAtLeast(1),(height*s).roundToInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(map); canvas.drawColor(Color.DKGRAY)
            val paint=Paint(Paint.FILTER_BITMAP_FLAG)
            // Crop fixed HUD on all interior tiles; gray represents unknown, not outside.
            for(t in tiles) {
                val b=BitmapFactory.decodeFile(File(root,t.name).absolutePath) ?: continue
                try {
                    val cx=(t.w*.12).toInt(); val cy=(t.h*.12).toInt()
                    val src=Rect(cx,cy,t.w-cx,t.h-cy)
                    val dst=Rect(((t.x-left+cx)*s).roundToInt(),((t.y-top+cy)*s).roundToInt(),((t.x-left+t.w-cx)*s).roundToInt(),((t.y-top+t.h-cy)*s).roundToInt())
                    canvas.drawBitmap(b,src,dst,paint)
                } finally { b.recycle() }
            }
            val out=ByteArrayOutputStream()
            map.compress(Bitmap.CompressFormat.JPEG,88,out)
            return result("SURVEY PREVIEW ONLY, not live coordinates. Gray = unobserved. Cyan = possible garden; dark blue = out of bounds per user. Do not claim four corners until visible. ${summary(tiles)}",out.toByteArray())
        } finally { map.recycle() }
    }

    companion object {
        private val GAME_PACKAGES=setOf("com.hnhs.endlesssea.gp","com.inflowgames.lb.gp")
        private val lock=Mutex()
    }
}
