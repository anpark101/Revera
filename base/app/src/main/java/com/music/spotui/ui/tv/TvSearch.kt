/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.SearchResults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

/** A provider can throw before returning a flow, while collecting, or finish without a result. */
internal suspend fun collectTvSearch(
    query: String,
    search: suspend (String) -> Flow<Response<SearchResults>>,
    onResult: (SearchResults) -> Unit,
    onFailure: () -> Unit,
) {
    var received = false
    try {
        search(query).collect { response ->
            when (response) {
                is Response.Success -> { received = true; onResult(response.data) }
                // Keep already displayed music results if a later podcast request fails.
                else -> Unit
            }
        }
    } catch (cancelled: CancellationException) {
        // Leaving the tab or submitting a newer query must still cancel the request.
        throw cancelled
    } catch (_: Exception) {
        if (!received) onFailure()
        return
    }
    if (!received) onFailure()
}
