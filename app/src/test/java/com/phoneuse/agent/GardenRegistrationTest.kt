package com.phoneuse.agent

import org.junit.Assert.*
import org.junit.Test

class GardenRegistrationTest {
    @Test fun flatWaterIsNeverAConfidentPosition() {
        val f=GardenRegistration.Frame(100,160,IntArray(16000){0xff35dce7.toInt()})
        assertNull(GardenRegistration.match(f,f))
    }
    @Test fun differentSizeIsRejected() {
        val a=GardenRegistration.Frame(80,100,IntArray(8000))
        val b=GardenRegistration.Frame(100,80,IntArray(8000))
        assertNull(GardenRegistration.match(a,b))
    }
    @Test fun fixedSceneTranslation() {
        val random=java.util.Random(73)
        val world=IntArray(180*220){random.nextInt() or 0xff000000.toInt()}
        fun at(x:Int,y:Int)=GardenRegistration.Frame(120,160,IntArray(120*160){i->world[(y+i/120)*180+x+i%120]})
        val m=GardenRegistration.match(at(10,10),at(26,22))
        assertNotNull(m)
        assertEquals(16,m!!.dx)
        assertEquals(12,m.dy)
    }
}
