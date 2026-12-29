package dev.tabgroups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionGroupsTest {
    private val groups = ExtensionGroups.DEFAULT
    private fun groupKeyOf(path: String) = groups.keyOf(path)
    private fun counterpartPaths(path: String) = groups.counterpartPaths(path, if (path.endsWith("h")) "cpp" else "h")

    @Test fun `same folder`() = assertEquals(groupKeyOf("C:/a/Foo.h"), groupKeyOf("C:/a/Foo.cpp"))

    @Test fun `unreal public and private`() =
        assertEquals(groupKeyOf("C:/M/Public/UI/Foo.h"), groupKeyOf("C:/M/Private/UI/Foo.cpp"))

    @Test fun `header beside a private folder`() = assertEquals(groupKeyOf("C:/M/Foo.h"), groupKeyOf("C:/M/Private/Foo.cpp"))

    @Test fun `different modules`() =
        assertNotEquals(groupKeyOf("C:/M1/Public/Foo.h"), groupKeyOf("C:/M2/Private/Foo.cpp"))

    @Test fun `different names`() = assertNotEquals(groupKeyOf("C:/a/Foo.h"), groupKeyOf("C:/a/FooBar.cpp"))

    @Test fun `other files`() {
        assertNull(groupKeyOf("C:/a/Foo.cs"))
        assertNull(groupKeyOf("C:/a.h/Foo"))
        assertNull(groupKeyOf("C:/a/Foo.generated.txt"))
    }

    @Test fun `generated header is separate`() =
        assertNotEquals(groupKeyOf("C:/a/Foo.generated.h"), groupKeyOf("C:/a/Foo.cpp"))

    private fun assertFinds(from: String, to: String) {
        assertTrue("$to in ${counterpartPaths(from)}", to in counterpartPaths(from))
        assertTrue("$from in ${counterpartPaths(to)}", from in counterpartPaths(to))
    }

    @Test fun `counterpart locations`() {
        assertFinds("C:/M/Foo.h", "C:/M/Foo.cpp")
        assertFinds("C:/M/Public/UI/Foo.h", "C:/M/Private/UI/Foo.cpp")
        assertFinds("C:/M/Classes/Foo.h", "C:/M/Private/Foo.cpp")
        assertFinds("C:/M/Foo.h", "C:/M/Private/Foo.cpp")
        assertFinds("C:/M/UI/Foo.h", "C:/M/Private/UI/Foo.cpp")
    }

    @Test fun `counterparts always share a group`() {
        for (path in listOf("C:/M/Public/UI/Foo.h", "C:/Public/M/Private/Foo.cpp", "C:/M/Foo.h")) {
            assertTrue(counterpartPaths(path).all { groupKeyOf(it) == groupKeyOf(path) && groups.extensionOf(it) != groups.extensionOf(path) })
        }
        assertEquals(emptyList<String>(), counterpartPaths("C:/M/Foo.cs"))
    }

    @Test fun `parses any number of extensions and groups`() {
        val parsed = ExtensionGroups.parse(" .H, *.cpp;inl  hpp\n\nxaml, xaml.cs\n")
        assertEquals(listOf(listOf("h", "cpp", "inl", "hpp"), listOf("xaml", "xaml.cs")), parsed.groups)
        assertEquals(parsed, ExtensionGroups.parse(parsed.toString()))
        assertEquals(emptyList<List<String>>(), ExtensionGroups.parse(" \n").groups)
    }

    private fun assertRejected(text: String, part: String) {
        val error = runCatching { ExtensionGroups.parse(text) }.exceptionOrNull()
        assertTrue("$error", error is IllegalArgumentException && part in error.message!!)
    }

    @Test fun `rejects unusable settings`() {
        assertRejected("h", "at least two")
        assertRejected("h, .H", "at least two")
        assertRejected("h, cpp\nh, c", "more than one line")
        assertRejected("h, c/pp", "not a valid")
        assertRejected("h, *", "not a valid")
        assertRejected("h, a..b", "not a valid")
    }

    @Test fun `longest extension wins`() {
        val parsed = ExtensionGroups.parse("xaml, xaml.cs\ncs, designer.cs")
        assertEquals("xaml.cs", parsed.extensionOf("C:/a/View.xaml.cs"))
        assertEquals("View", parsed.baseName("C:/a/View.xaml.cs"))
        assertEquals(parsed.keyOf("C:/a/View.xaml"), parsed.keyOf("C:/a/View.xaml.cs"))
        assertEquals("cs", parsed.extensionOf("C:/a/View.cs"))
        assertNotEquals(parsed.keyOf("C:/a/View.cs"), parsed.keyOf("C:/a/View.xaml"))
        assertNull(parsed.extensionOf("C:/a/.xaml"))
    }
}
