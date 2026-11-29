/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.SearchResults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class TvSearchTest {
    @Test fun providerThrowBeforeFlowBecomesFailure() = runTest {
        var failed = false
        collectTvSearch("song", { throw IllegalStateException("provider unavailable") },
            { fail("unexpected result") }, { failed = true })
        assertTrue(failed)
    }

    @Test fun providerThrowDuringCollectionBecomesFailure() = runTest {
        var failed = false
        collectTvSearch("song", { flow { emit(Response.Loading()); throw IllegalArgumentException("bad metadata") } },
            { fail("unexpected result") }, { failed = true })
        assertTrue(failed)
    }

    @Test fun emptyFlowBecomesFailure() = runTest {
        var failed = false
        collectTvSearch("song", { emptyFlow() }, {}, { failed = true })
        assertTrue(failed)
    }

    @Test fun errorResponseBecomesFailure() = runTest {
        var failed = false
        collectTvSearch("song", { flowOf(Response.Error("offline")) }, {}, { failed = true })
        assertTrue(failed)
    }

    @Test fun subsequentResultsAreNotDiscarded() = runTest {
        var count = 0
        collectTvSearch("song", { flowOf(Response.Loading(), Response.Success(SearchResults()), Response.Success(SearchResults())) },
            { count++ }, { fail("unexpected failure") })
        assertEquals(2, count)
    }

    @Test fun failedEnrichmentKeepsExistingResults() = runTest {
        var count = 0
        collectTvSearch("song", { flow { emit(Response.Success(SearchResults())); throw IllegalStateException("podcast unavailable") } },
            { count++ }, { fail("discarded music results") })
        assertEquals(1, count)
    }

    @Test fun cancellationIsNotAnError() = runTest {
        try {
            collectTvSearch("song", { throw CancellationException("left tab") }, {}, { fail("reported cancellation") })
            fail("swallowed cancellation")
        } catch (_: CancellationException) {
            // The request's owning LaunchedEffect is allowed to cancel normally.
        }
    }
}
