package com.streamvault.data.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FtsQueryUtilsTest {

    @Test
    fun `toFtsPrefixQuery joins multiple tokens with whitespace for fts4`() {
        assertThat("no place".toFtsPrefixQuery()).isEqualTo("no* place*")
    }

    @Test
    fun `toFtsPrefixQuery splits on punctuation like the unicode61 tokenizer`() {
        assertThat("Spider-Man".toFtsPrefixQuery()).isEqualTo("spider* man*")
        assertThat("X-Men".toFtsPrefixQuery()).isEqualTo("x* men*")
        assertThat("9-1-1".toFtsPrefixQuery()).isEqualTo("9* 1* 1*")
        assertThat("L'Équipe".toFtsPrefixQuery()).isEqualTo("l* équipe*")
        assertThat("AC/DC".toFtsPrefixQuery()).isEqualTo("ac* dc*")
        assertThat("S.W.A.T.".toFtsPrefixQuery()).isEqualTo("s* w* a* t*")
        assertThat("snake_case".toFtsPrefixQuery()).isEqualTo("snake* case*")
    }

    @Test
    fun `toFtsPrefixQuery keeps one character tokens in multi token queries only`() {
        assertThat("Vitamin C".toFtsPrefixQuery()).isEqualTo("vitamin* c*")
        assertThat("a".toFtsPrefixQuery()).isNull()
        assertThat("!a!".toFtsPrefixQuery()).isNull()
        assertThat("   ".toFtsPrefixQuery()).isNull()
        assertThat("---".toFtsPrefixQuery()).isNull()
    }

    @Test
    fun `toFtsPrefixQuery keeps CJK text including a lone character`() {
        assertThat("剧".toFtsPrefixQuery()).isEqualTo("剧*")
        assertThat("进击的巨人".toFtsPrefixQuery()).isEqualTo("进击的巨人*")
    }

    @Test
    fun `toFtsPrefixQuery never emits fts operators or syntax characters`() {
        assertThat("foo OR bar".toFtsPrefixQuery()).isEqualTo("foo* or* bar*")
        assertThat("a NEAR/2 b".toFtsPrefixQuery()).isEqualTo("a* near* 2* b*")
        assertThat("\"foo\" -bar *baz ^qux col:val (x)".toFtsPrefixQuery())
            .isEqualTo("foo* bar* baz* qux* col* val* x*")
    }

    @Test
    fun `containsCjk detects han kana and hangul anywhere in the query`() {
        assertThat("演义".containsCjk()).isTrue()
        assertThat("One Piece ワンピース".containsCjk()).isTrue()
        assertThat("이상한 변호사".containsCjk()).isTrue()
        assertThat("Spider-Man".containsCjk()).isFalse()
        assertThat("L'Équipe".containsCjk()).isFalse()
    }

    @Test
    fun `ftsCandidateCap bounds only a single token shorter than three characters`() {
        val cap = com.streamvault.data.local.dao.SearchDao.SHORT_QUERY_FTS_CANDIDATE_CAP
        val unbounded = com.streamvault.data.local.dao.SearchDao.UNBOUNDED_FTS_CANDIDATES
        assertThat("tv".toFtsPrefixQuery()!!.ftsCandidateCap()).isEqualTo(cap)
        assertThat("9-1-1".toFtsPrefixQuery()!!.ftsCandidateCap()).isEqualTo(unbounded)
        assertThat("th".toFtsPrefixQuery()!!.ftsCandidateCap()).isEqualTo(cap)
        assertThat("Vitamin C".toFtsPrefixQuery()!!.ftsCandidateCap()).isEqualTo(unbounded)
        assertThat("abc".toFtsPrefixQuery()!!.ftsCandidateCap()).isEqualTo(unbounded)
        assertThat("star wars".toFtsPrefixQuery()!!.ftsCandidateCap()).isEqualTo(unbounded)
    }

    @Test
    fun `requiresNormalizedSearch flags scripts whose variants fts cannot unify`() {
        assertThat("أحمد".requiresNormalizedSearch()).isTrue()
        assertThat("елки".requiresNormalizedSearch()).isTrue()
        assertThat("οδος".requiresNormalizedSearch()).isTrue()
        assertThat("Spider-Man".requiresNormalizedSearch()).isFalse()
        assertThat("L'Équipe".requiresNormalizedSearch()).isFalse()
        assertThat("三国演义".requiresNormalizedSearch()).isFalse()
    }

    @Test
    fun `single cjk character produces an fts query but single latin does not`() {
        assertThat("猫".toFtsPrefixQuery()).isEqualTo("猫*")
        assertThat("a".toFtsPrefixQuery()).isNull()
    }
}
