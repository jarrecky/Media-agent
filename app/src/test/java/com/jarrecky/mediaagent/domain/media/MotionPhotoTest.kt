package com.jarrecky.mediaagent.domain.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionPhotoTest {
    private val soi = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
    private val eoi = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    private val picture = ByteArray(500) { (it % 200).toByte() }
    private val video = ByteArray(1000) { 7 }

    private fun googleMotionPhoto(): ByteArray {
        val xmp = """<x:xmpmeta><rdf:Description GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1">
            <Container:Directory><rdf:Seq>
            <rdf:li><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0"/></rdf:li>
            <rdf:li><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="${video.size}"/></rdf:li>
            </rdf:Seq></Container:Directory></rdf:Description></x:xmpmeta>""".toByteArray()
        return soi + xmp + picture + eoi + video
    }

    private fun samsungMotionPhoto(): ByteArray =
        soi + "Exif date and GPS".toByteArray() + picture + eoi + "MotionPhoto_Data".toByteArray() + video + "SEFHxxxxSEFT".toByteArray()

    @Test
    fun `google motion photo loses exactly its video and its flag`() {
        val file = googleMotionPhoto()
        val start = MotionPhoto.videoStart(file.copyOfRange(0, 1024), file.copyOfRange(file.size - 512, file.size), file.size.toLong())
        assertEquals((file.size - video.size).toLong(), start)
        val out = MotionPhoto.strip(file, start!!)!!
        assertEquals(file.size - video.size, out.size)
        val text = String(out, Charsets.ISO_8859_1)
        assertTrue(text.contains("MotionPhoto=\"0\""))
        assertFalse(text.contains("MotionPhoto=\"1\""))
        assertArrayEquals(picture, out.copyOfRange(out.size - 2 - picture.size, out.size - 2)) // picture untouched
    }

    @Test
    fun `samsung motion photo is cut at its marker`() {
        val file = samsungMotionPhoto()
        val tail = file.copyOfRange(file.size - 1100, file.size)
        val start = MotionPhoto.videoStart(file.copyOfRange(0, 64), tail, file.size.toLong())!!
        val out = MotionPhoto.strip(file, start)!!
        assertEquals(soi.size + "Exif date and GPS".length + picture.size + eoi.size, out.size)
    }

    @Test
    fun `ordinary photo is not a motion photo`() {
        val file = soi + picture + eoi
        assertNull(MotionPhoto.videoStart(file, file, file.size.toLong()))
    }

    @Test
    fun `nothing is cut when the picture wouldn't end properly`() {
        val file = googleMotionPhoto()
        assertNull(MotionPhoto.strip(file, (file.size - video.size - 10).toLong())) // inside the picture
    }
}
