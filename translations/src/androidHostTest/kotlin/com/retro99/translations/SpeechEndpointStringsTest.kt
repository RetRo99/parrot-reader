package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class SpeechEndpointStringsTest {
    @Test fun everySpeechEndpointDescriptionNamesMiMoAndOpenAI() {
        File("src/commonMain/composeResources").walkTopDown().filter { it.name == "strings.xml" }.forEach { file ->
            val description = Regex("""<string name="endpoint_desc">(.*?)</string>""").find(file.readText()) ?: return@forEach
            assertTrue("MiMo" in description.groupValues[1] && "OpenAI" in description.groupValues[1], "${file.parentFile.name}: endpoint_desc must name MiMo and OpenAI")
        }
    }
}
