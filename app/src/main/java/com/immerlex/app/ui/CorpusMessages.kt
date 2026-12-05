package com.immerlex.app.ui

import com.immerlex.app.R
import com.immerlex.core.corpus.CorpusFailure
import com.immerlex.core.corpus.CorpusSyncOutcome

fun CorpusSyncOutcome.toUiMessage(): UiMessage = when (this) {
    is CorpusSyncOutcome.Failed -> if (failure == CorpusFailure.HTTP && httpStatus != null) {
        UiMessage(R.string.corpus_fail_http_code, listOf(httpStatus))
    } else {
        UiMessage(corpusFailureLabel(failure))
    }

    is CorpusSyncOutcome.Stored -> when {
        added > 0 && skipped > 0 ->
            UiMessage(R.string.corpus_stored_and_skipped, listOf(added, sentences, skipped))

        added > 0 -> UiMessage(R.string.corpus_stored, listOf(added, sentences))
        skipped > 0 -> UiMessage(R.string.corpus_all_known, listOf(skipped))
        else -> UiMessage(R.string.corpus_nothing)
    }
}

/** 「连不上」和「认不出正文」是两件事：前者换个时间再试，后者改用贴正文。 */
fun corpusFailureLabel(failure: CorpusFailure): Int = when (failure) {
    CorpusFailure.NOT_CONFIGURED -> R.string.corpus_fail_not_configured
    CorpusFailure.BAD_URL -> R.string.corpus_fail_bad_url
    CorpusFailure.UNREACHABLE -> R.string.corpus_fail_unreachable
    CorpusFailure.TIMEOUT -> R.string.corpus_fail_timeout
    CorpusFailure.TLS -> R.string.corpus_fail_tls
    CorpusFailure.HTTP -> R.string.corpus_fail_http
    CorpusFailure.EMPTY_BODY -> R.string.corpus_fail_empty_body
    CorpusFailure.UNSUPPORTED -> R.string.corpus_fail_unsupported
    CorpusFailure.RESPONSE -> R.string.corpus_fail_response
    CorpusFailure.LOCAL -> R.string.corpus_fail_local
}
