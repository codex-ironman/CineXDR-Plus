package com.cinexdr

import kotlin.test.Test
import kotlin.test.assertEquals

class LabelTest {
    /** Names a site wrote for its own page (StremioX's subtitles) read as plain words. */
    @Test fun plain() {
        assertEquals("English 5", plainLabel("English &nbsp; <i class=\"fa fa-check\"></i> 5"))
        assertEquals("English HD", plainLabel("English &nbsp; <span class=\"plyr__badge\" title=\"x\">HD</span>"))
        assertEquals("Tom & Jerry 'Live'", plainLabel("Tom &amp; Jerry &#39;Live&#39;"))
        assertEquals("English", plainLabel("  English "))
        assertEquals("<i></i>", plainLabel("<i></i>"))
    }
}
