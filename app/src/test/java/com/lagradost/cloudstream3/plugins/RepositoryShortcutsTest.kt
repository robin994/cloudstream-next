package com.lagradost.cloudstream3.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepositoryShortcutsTest {
    private val manifest =
        "https://raw.githubusercontent.com/robin994/doGiorsHadEnough/builds/repo.json"

    @Test fun resolvesKnownAlias() {
        assertEquals(manifest, RepositoryShortcuts.resolve("robin994"))
        assertEquals(manifest, RepositoryShortcuts.resolve("  ROBIN994  "))
    }

    @Test fun leavesOtherRepositoriesAndUrlsUntouched() {
        listOf("doGior", "!robin994", "robin994-other", "", manifest,
            "https://cutt.ly/robin994").forEach {
            assertNull(RepositoryShortcuts.resolve(it))
        }
    }
}
