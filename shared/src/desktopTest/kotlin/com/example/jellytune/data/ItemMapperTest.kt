package com.example.jellytune.data

import com.example.jellytune.api.BaseItemDto
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ItemMapperTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** Now Playing opens artistIds[i] for artists[i]: both come from ArtistItems, so they stay paired. */
    @Test
    fun artistNamesAndIdsStayPaired() {
        val d = json.decodeFromString(
            BaseItemDto.serializer(),
            """{"Id":"t","Name":"Song","Type":"Audio","Artists":["Röbin","Other","Ana"],
               "ArtistItems":[{"Id":"i1","Name":"Röbin"},{"Id":"i3","Name":"Ana"}]}""",
        )
        val t = ItemMapper.track(d)
        assertEquals(listOf("Röbin", "Ana"), t.artists)
        assertEquals(listOf("i1", "i3"), t.artistIds)
    }

    @Test
    fun withoutArtistItemsTheNamesHaveNoIds() {
        val d = json.decodeFromString(BaseItemDto.serializer(), """{"Id":"t","Name":"Song","Type":"Audio","Artists":["Röbin"]}""")
        val t = ItemMapper.track(d)
        assertEquals(listOf("Röbin"), t.artists)
        assertEquals(emptyList<String>(), t.artistIds)
    }
}
