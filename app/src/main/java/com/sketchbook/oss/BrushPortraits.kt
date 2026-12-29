package com.sketchbook.oss

import android.graphics.*
import kotlin.math.*

/** The 39 fixed catalog portraits are drawn once, on first use. Custom brushes retain their icons. */
internal class BrushPortraits {
    private val icons = arrayOfNulls<Bitmap>(39)
    private val filter = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val square = RectF()
    fun blit(c:Canvas, box:RectF, icon:Bitmap) {
        val r = min(box.width(),box.height())*.5f
        square.set(box.centerX()-r,box.centerY()-r,box.centerX()+r,box.centerY()+r)
        c.drawBitmap(icon,null,square,filter)
    }
    fun draw(c:Canvas, box:RectF, id:String):Boolean {
        if(id.length !in 2..3 || id[0]!='b' && id[0]!='t')return false
        val n=id.substring(1).toIntOrNull() ?: return false
        val texture=id[0]=='t'
        if(n !in 1..(if(texture)10 else 29))return false
        val key=if(texture)28+n else n-1
        val image=icons[key] ?: Bitmap.createBitmap(172,172,Bitmap.Config.ARGB_8888).also{
            val art=Portrait(Canvas(it))
            if(texture)art.swatch(n) else art.tool(n)
            icons[key]=it
        }
        blit(c,box,image)
        return true
    }
    private class Portrait(val c:Canvas) {
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND}
        private val path=Path()
        private val dark=0xff202932.toInt()
        private val light=0xfff6f4ec.toInt()
        private val gold=0xffcf9450.toInt()
        private val silver=0xffa4b4c4.toInt()
        private val blue=0xff277b98.toInt()
        private val brass=0xffebc17b.toInt()
        private val brown=0xff734735.toInt()
        private val rose=0xffc64e45.toInt()
        private fun tone(v:Int,k:Float)=Color.rgb(min(255,(Color.red(v)*k).toInt()),min(255,(Color.green(v)*k).toInt()),min(255,(Color.blue(v)*k).toInt()))
        private fun ink(v:Int,half:Float=0f){
            pen.style=Paint.Style.FILL
            pen.color=v
            pen.shader=if(half==0f)null else LinearGradient(-half,0f,half,0f,
                intArrayOf(tone(v,.65f),tone(v,1.16f),tone(v,1.04f),v,tone(v,.62f)),
                floatArrayOf(0f,.23f,.35f,.68f,1f),Shader.TileMode.CLAMP)
        }
        private fun tube(color:Int,r:Int,y:Int,y2:Int,corner:Int=2){
            ink(color,r.toFloat())
            c.drawRoundRect(-r.toFloat(),y.toFloat(),r.toFloat(),y2.toFloat(),corner.toFloat(),corner.toFloat(),pen)
        }
        private fun dot(color:Int,x:Float,y:Float,r:Float){ink(color);c.drawCircle(x,y,r,pen)}
        private fun line(v:Int,x:Float,y:Float,u:Float,z:Float,w:Float){ink(v);pen.strokeWidth=w;c.drawLine(x,y,u,z,pen)}
        private fun poly(v:Int,r:Int,vararg xy:Int){
            ink(v,r.toFloat());path.rewind();path.moveTo(xy[0].toFloat(),xy[1].toFloat())
            for(i in 2 until xy.size step 2)path.lineTo(xy[i].toFloat(),xy[i+1].toFloat())
            path.close();c.drawPath(path,pen)
        }
        fun tool(n:Int) {
            c.translate(86f,0f)
            if(n<=8){
                val body=intArrayOf(0xffd4862e.toInt(),blue,0xff2a507e.toInt(),dark,rose,0xff408671.toInt(),0xff755089.toInt(),brown)[n-1]
                val r=if(n==5)29 else 34
                val tip=if(n==4)11 else if(n==3)6 else 2
                poly(0xffdeb382.toInt(),r,-tip,6,tip,6,r,80,-r,80)
                poly(dark,14,-tip,6,tip,6,tip+10,30,-tip-10,30)
                poly(body,r,-r,73,-r/2,65,0,74,r/2,65,r,73,r,165,-r,165)
                line(0x3effffff,-r*.54f,69f,-r*.54f,162f,3f)
                line(0x40202636,r*.54f,69f,r*.54f,162f,3f)
                ink(light);pen.typeface=Typeface.create("sans-serif-condensed",Typeface.BOLD)
                pen.textAlign=Paint.Align.CENTER;pen.textSize=31f
                c.drawText(listOf("H","2B","4B","6B","HB","S","D","F")[n-1],0f,123f,pen)
                tube(brass,r,146,151)
                return
            }
            when(n){
                9,10->{
                    val r=if(n==9)42 else 49
                    tube(if(n==9)0xfff79d91.toInt() else 0xffadbcd2.toInt(),r,19,161,if(n==9)9 else 42)
                    tube(if(n==9)blue else dark,r+1,79,156,4)
                    tube(light,r+1,87,94)
                    tube(brass,r+1,137,140)
                }
                11,22,23->{
                    val color=when(n){11->rose;22->blue;else->0xff70479b.toInt()}
                    when(n){
                        11->poly(dark,22,-20,34,20,9,20,70,-20,70)
                        22->tube(dark,30,19,78)
                        else->poly(dark,18,-17,54,0,4,17,54,17,68,-17,68)
                    }
                    tube(color,32,61,78)
                    tube(0xff46515e.toInt(),38,75,165,8)
                    tube(color,38,84,99);tube(silver,38,107,111)
                }
                12,13->{
                    val size=if(n==12)14 else 26
                    val rng=java.util.Random(52)
                    repeat(74){val y=rng.nextFloat()*54+3;dot(if(n==12)blue else dark,(rng.nextFloat()-.5f)*(66-y)*size/15,y,rng.nextFloat()*2+1)}
                    tube(dark,8,57,85)
                    poly(silver,28,-11,69,11,69,31,122,-31,122)
                    tube(dark,34,114,165)
                    tube(if(n==12)blue else gold,34,126,137)
                }
                14,15,16,20,21->{
                    val nib=when(n){14->4;15->11;16->16;20->19;else->27}
                    val body=when(n){14->blue;15->dark;16->rose;20->0xff409182.toInt();else->0xff95887c.toInt()}
                    if(n==16 || n==21)poly(if(n==16)dark else silver,nib,0,6,nib,49,0,81,-nib,49)
                    else tube(dark,nib,11,68,nib)
                    poly(if(n==21)brass else silver,27,-nib-2,48,nib+2,48,29,98,-29,98)
                    tube(body,32,88,165,6)
                    tube(if(n==16)gold else silver,32,100,107)
                    if(n!=21)for(i in 0..2)tube(0xff384251.toInt(),32,119+i*12,123+i*12)
                }
                17,18->{
                    val r=if(n==17)2 else 21
                    poly(if(n==17)brass else silver,38,-r,5,r,5,38,76,22,116,-22,116,-38,76)
                    line(dark,0f,5f,0f,66f,4f);dot(dark,0f,65f,7f)
                    tube(dark,33,107,165,8);tube(gold,33,115,123)
                }
                24,25->{
                    val tone=if(n==24)0xffca643e.toInt() else 0xff373a41.toInt()
                    poly(tone,39,-39,26,26,12,39,22,39,164,-39,164)
                    poly(0x5fffffff,0,-39,26,26,12,39,22,-24,37)
                    line(0x6affffff,-24f,38f,-24f,162f,3f)
                    val rng=java.util.Random(89)
                    repeat(145){dot(0x52ffffff,rng.nextFloat()*73-37,rng.nextFloat()*120+39,1.6f)}
                    if(n==24){tube(light,41,90,155);tube(gold,41,102,108)}
                }
                else->{
                    val radius=when(n){19->27;26->42;27->47;28->54;else->65}
                    val base=if(n==29)22 else radius-4
                    val hue=when(n){19->blue;26->brown;27->gold;28->0xffb99062.toInt();else->brown}
                    val rng=java.util.Random(3)
                    for(i in -radius..radius){
                        val f=i.toFloat()/radius
                        val y=when(n){19->7+68*f*f;27->rng.nextFloat()*26+9;28->22+13*f;29->10+23*f*f;else->14f}
                        val x=if(n==19)i*.2f else i.toFloat()
                        line(tone(hue,.62f+rng.nextFloat()*.52f),x,y,base*f,111f,4.4f)
                    }
                    tube(if(n==19 || n==28)blue else dark,base-2,127,165)
                    tube(silver,base+2,99,143)
                    tube(dark,base+2,107,111);tube(dark,base+2,132,135)
                }
            }
        }
        fun swatch(n:Int){
            val cyan=0xff82e5e2.toInt()
            val accent=intArrayOf(brass,silver,0xffefb7a1.toInt(),light,brass,cyan,light,0xff87c3ff.toInt(),0xffefa369.toInt(),0xffd4a7fc.toInt())[n-1]
            val bg=0xff202b3d.toInt()
            ink(bg);c.drawRoundRect(0f,0f,172f,172f,27f,27f,pen)
            c.translate(86f,86f)
            val rng=java.util.Random(9L+n)
            when(n){
                1,3,4->{
                    c.rotate(-27f)
                    val z=if(n==4)25 else if(n==3)16 else 8
                    val rows=if(n==4)1 else if(n==3)2 else 3
                    repeat(rows){j->
                        val y=(j-(rows-1)*.5f)*40
                        for(i in 0..400){
                            val x=rng.nextFloat()*108-54
                            val t=y+(rng.nextFloat()-.5f)*z*2
                            dot(accent,x,t,1+rng.nextFloat()*2.5f)
                        }
                    }
                }
                2,10->{
                    repeat(640){
                        val d=sqrt(rng.nextFloat())*67
                        val a=if(n==10)d*.055f+(it%3)*2.0944f+rng.nextFloat()*.83f else rng.nextFloat()*6.2832f
                        dot(accent,cos(a)*d,sin(a)*d,.8f+(1-d/75)*3.7f)
                    }
                }
                5,7->{
                    if(n==7)c.rotate(45f)
                    for(i in -3..3){
                        val p=i*15f
                        line(accent,p,-55f,p,55f,if(n==7)4f else 6f)
                        line(if(n==7)silver else light,-55f,p,55f,p,3f)
                    }
                }
                6,8,9->{
                    val count=when(n){6->8;8->6;else->18}
                    repeat(count){i->
                        when(n){
                            6->{line(accent,0f,-67f,36f,2f,4f);line(light,0f,-67f,-36f,2f,3f)}
                            8->{line(accent,0f,0f,0f,-65f,6f);for(y in listOf(-26f,-42f))for(x in listOf(-17f,17f))line(light,0f,y,x,y-14,5f)}
                            9->{line(accent,0f,-18f,0f,if(i%2==0)-66f else -46f,6f)}
                        }
                        c.rotate(360f/count)
                    }
                }
            }
        }
    }
}
