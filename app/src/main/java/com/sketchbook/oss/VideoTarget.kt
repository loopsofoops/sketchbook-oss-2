package com.sketchbook.oss

import android.media.*
import android.view.Surface
import android.os.Build
import java.io.File
import kotlin.math.*

internal object VideoTarget {
    data class Started(val codec:MediaCodec,val surface:Surface,val fps:Int,val bitrate:Int)
    fun start(webm:Boolean,w:Int,h:Int):Started {
        val formats=if(webm) listOf(MediaFormat.MIMETYPE_VIDEO_VP9,MediaFormat.MIMETYPE_VIDEO_VP8)
            else listOf(MediaFormat.MIMETYPE_VIDEO_AVC,MediaFormat.MIMETYPE_VIDEO_HEVC)
        val codecs=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
            .sortedByDescending{ Build.VERSION.SDK_INT>=29 && it.isHardwareAccelerated }
        for(rate in intArrayOf(60,30,24))for(mime in formats)for(info in codecs){
            if(!info.supportedTypes.contains(mime))continue
            var enc:MediaCodec?=null;var surface:Surface?=null
            try {
                val caps=info.getCapabilitiesForType(mime)
                val v=caps.videoCapabilities?:continue
                val size=v.isSizeSupported(w,h)
                val acceptsSurface=caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                if(!size || !acceptsSurface){
                    if(rate==60)RunLog.event("codec skip ${info.name} ${w}x$h size=$size surface=$acceptsSurface align=${v.widthAlignment}x${v.heightAlignment}")
                    continue
                }
                if(!v.areSizeAndRateSupported(w,h,rate.toDouble()) && rate!=24)continue
                val bitrate=v.bitrateRange.clamp((w.toLong()*h*rate*.20).toLong().coerceIn(3000000L,90000000L).toInt())
                val fmt=MediaFormat.createVideoFormat(mime,w,h).apply{
                    setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE,bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE,rate)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
                }
                enc=MediaCodec.createByCodecName(info.name)
                enc.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface=enc.createInputSurface();enc.start()
                RunLog.event("codec ${info.name} $mime ${w}x$h fps=$rate bps=$bitrate")
                return Started(enc,surface,rate,bitrate)
            }catch(e:Exception){
                RunLog.error("configure ${info.name} ${w}x$h @$rate",e)
                runCatching { surface?.release() };runCatching { enc?.release() }
            }
        }
        error("No exact ${w}×$h ${if(webm) "WebM" else "MP4"} encoder. Canvas unchanged.")
    }

    fun verify(file:File,w:Int,h:Int,frames:Int) {
        val ex=MediaExtractor()
        try{
            ex.setDataSource(file.absolutePath)
            val track=(0 until ex.trackCount).first {ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true}
            val fmt=ex.getTrackFormat(track)
            val rw=fmt.getInteger(MediaFormat.KEY_WIDTH);val rh=fmt.getInteger(MediaFormat.KEY_HEIGHT)
            check(w==rw && h==rh){"Encoder returned ${rw}×$rh instead of ${w}×$h"}
            ex.selectTrack(track)
            var last=-1L;var n=0
            while(ex.sampleTime>=0){
                val t=ex.sampleTime;check(t>last){"Non-monotonic frame"}
                last=t;n++
                if(!ex.advance())break
            }
            RunLog.event("video check ${rw}x$rh frames=$n/$frames lastUs=$last bytes=${file.length()}")
            check(n==frames){"Incomplete video ($n/$frames frames)"}
        }finally{ex.release()}
    }
}
