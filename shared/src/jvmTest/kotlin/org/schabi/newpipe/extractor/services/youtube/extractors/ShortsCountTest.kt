package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals

/** Exercise the bundled extractor with the original response, without rewriting any feed JSON. */
class ShortsCountTest {
    @Test fun readsBothViewCountLayouts() {
        fun count(value: String): Long {
            val model = JsonParser.`object`().from("""{"overlayMetadata":{
                "secondaryText":{"content":"9 views"},
                "secondRow":{"metadataParts":[{"text":{"content":"$value"}}]}
            }}""")
            return YoutubeShortsLockupInfoItemExtractor(model).viewCount
        }
        assertEquals(12_000L, count("12K views"))
        assertEquals(9L, count(""))
    }
}
