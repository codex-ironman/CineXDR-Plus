package com.cinexdr

import java.awt.Color
import java.awt.image.BufferedImage
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlin.io.encoding.Base64
import kotlin.test.*

fun picture(w: Int, h: Int, c: Color) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply { createGraphics().run { color = c; fillRect(0, 0, w, h); color = Color.WHITE; fillOval(w / 4, h / 4, w / 2, h / 2) } }
/** Several pictures, each a tenth of a second. */
fun gif(vararg frames: BufferedImage): ByteArray {
        val w = ImageIO.getImageWritersByFormatName("gif").next(); val out = java.io.ByteArrayOutputStream()
        w.output = ImageIO.createImageOutputStream(out); w.prepareWriteSequence(null)
        for (f in frames) {
            val meta = w.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(f), null)
            val root = meta.getAsTree(meta.nativeMetadataFormatName) as IIOMetadataNode
            val g = (0 until root.length).map { root.item(it) as IIOMetadataNode }.first { it.nodeName == "GraphicControlExtension" }
            g.setAttribute("delayTime", "10"); g.setAttribute("disposalMethod", "none")
            meta.setFromTree(meta.nativeMetadataFormatName, root)
            w.writeToSequence(IIOImage(f, null, meta), null)
        }
        w.endWriteSequence(); (w.output as javax.imageio.stream.ImageOutputStream).close()
        return out.toByteArray()
}

/** A picture chosen for a profile: a photo made a small square, a GIF that moves kept as it is. */
class PhotoTest {

    @Test fun photo() {
        val big = java.io.ByteArrayOutputStream().also { ImageIO.write(picture(3000, 2000, Color.RED), "png", it) }.toByteArray()
        val c = choosePhoto(big)!!
        assertFalse(c.stillGif); assertTrue(c.text.length <= 24_000)
        val back = ImageIO.read(Base64.decode(c.text).inputStream())
        assertEquals(256, back.width); assertEquals(256, back.height)
        assertNull(choosePhoto("not a picture".encodeToByteArray()))
    }

    @Test fun movingGif() {
        val bytes = gif(picture(300, 200, Color.RED), picture(300, 200, Color.BLUE), picture(300, 200, Color.GREEN))
        val c = choosePhoto(bytes)!!
        assertFalse(c.stillGif); assertContentEquals(bytes, Base64.decode(c.text))
        val f = gifFrames(bytes, 192)!!
        assertEquals(3, f.pictures.size); assertEquals(listOf(100, 100, 100), f.ms); assertEquals(192, f.pictures[0].width)
        // One picture alone doesn't move: a photo of it.
        val one = gif(picture(300, 200, Color.RED))
        assertNull(gifFrames(one, 192)); assertFalse(isGif(Base64.decode(choosePhoto(one)!!.text)))
    }
}
