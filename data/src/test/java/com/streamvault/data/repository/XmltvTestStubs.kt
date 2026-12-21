package com.streamvault.data.repository

import com.streamvault.data.parser.XmltvParseResult
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.OngoingStubbing

/** Runs [block] for a mocked streaming parse and reports a document whose root element closed. */
internal fun <T> OngoingStubbing<T>.thenAnswerParsed(block: (InvocationOnMock) -> Any?): OngoingStubbing<T> =
    thenAnswer {
        block(it)
        XmltvParseResult(rootClosed = true)
    }
