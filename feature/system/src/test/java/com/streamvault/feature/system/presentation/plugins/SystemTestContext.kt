package com.streamvault.feature.system.presentation.plugins

import android.content.Context
import org.mockito.Answers
import org.mockito.kotlin.mock
import org.mockito.stubbing.Answer

/** Context whose getString returns a deterministic token so tests can assert resource usage without Android resources. */
internal fun fakeSystemContext(): Context = mock<Context>(
    defaultAnswer = Answer { call ->
        if (call.method.name == "getString") {
            fakeSystemString(call.arguments[0] as Int, *call.arguments.drop(1).toTypedArray())
        } else {
            Answers.RETURNS_DEFAULTS.answer(call)
        }
    }
)

internal fun fakeSystemString(resId: Int, vararg args: Any?): String =
    "res:$resId" + if (args.isEmpty()) "" else args.joinToString(prefix = "[", postfix = "]")
