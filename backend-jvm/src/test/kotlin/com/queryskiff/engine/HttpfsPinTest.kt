package com.queryskiff.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/**
 * HEL-1020: the image build puts DuckDB's httpfs extension in place only when its bytes hash to the sha256 pinned in
 * pom.xml beside the DuckDB version (backend-jvm/fetch-httpfs.sh, run by the Dockerfile's httpfs stage). Was: plain
 * http and no check, so anyone on the path could swap native code that runs inside this process.
 */
class HttpfsPinTest {
    private val dir = listOf(File("."), File("backend-jvm")).first { File(it, "fetch-httpfs.sh").isFile }
    private val script = File(dir, "fetch-httpfs.sh")
    private val pom = File(dir, "pom.xml").readText()
    private val dockerfile = File(dir, "Dockerfile").readText()

    private fun prop(name: String) = Regex("<$name>([^<]*)</$name>").find(pom)!!.groupValues[1]
    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun gz(f: File, b: ByteArray) = GZIPOutputStream(f.outputStream()).use { it.write(b) }

    private fun run(pomFile: File, root: File, src: String): Pair<Int, String> {
        val p = ProcessBuilder("sh", script.path, pomFile.path, root.path, src).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    /** A pom like the real one, pinning [sha] for version 1.1.3. */
    private fun pomPinning(tmp: File, sha: String) = File(tmp, "pom.xml").apply {
        writeText("<project><properties><duckdb.version>1.1.3</duckdb.version><duckdb.platform>linux_amd64_gcc4</duckdb.platform>" +
            "<duckdb.httpfs.sha256>$sha</duckdb.httpfs.sha256></properties></project>")
    }

    @Test
    fun `the pin lives in git next to the DuckDB version, and the jdbc driver uses that version`() {
        assertTrue(Regex("^[0-9]+\\.[0-9]+\\.[0-9]+$").matches(prop("duckdb.version")))
        assertTrue(Regex("^[0-9a-f]{64}$").matches(prop("duckdb.httpfs.sha256")))
        assertEquals("linux_amd64_gcc4", prop("duckdb.platform"), "the directory duckdb_jdbc on linux x86_64 reads (not linux_amd64)")
        assertTrue(Regex("<artifactId>duckdb_jdbc</artifactId>\\s*<version>\\$\\{duckdb.version}</version>").containsMatchIn(pom),
            "duckdb_jdbc must use duckdb.version, so the driver and the extension cannot drift apart")
    }

    @Test
    fun `the image gets the extension only through the checked stage, never over plain http`() {
        assertFalse(dockerfile.contains("http://"), "no plain-http fetch anywhere in the Dockerfile")
        assertTrue(dockerfile.contains("RUN sh /x/fetch-httpfs.sh /x/pom.xml /ext"))
        assertTrue(dockerfile.contains("COPY --from=httpfs /ext/ /root/.duckdb/extensions/"))
        assertFalse(Regex("extensions\\.duckdb\\.org").containsMatchIn(dockerfile.lines().filter { it.startsWith("RUN") }.joinToString("\n")),
            "the only fetch is the script's")
    }

    @Test
    fun `the right bytes land in the version's directory`(@TempDir tmp: File) {
        val ext = "a stand-in extension".toByteArray()
        val src = File(tmp, "x.gz").also { gz(it, ext) }
        val (rc, out) = run(pomPinning(tmp, sha256(ext)), File(tmp, "root"), src.path)
        assertEquals(0, rc, out)
        assertEquals(sha256(ext), sha256(File(tmp, "root/v1.1.3/linux_amd64_gcc4/httpfs.duckdb_extension").readBytes()))
    }

    @Test
    fun `a tampered file fails the build and leaves nothing behind`(@TempDir tmp: File) {
        val ext = "a stand-in extension".toByteArray()
        val src = File(tmp, "x.gz").also { gz(it, ext + 'x'.code.toByte()) }
        val (rc, out) = run(pomPinning(tmp, sha256(ext)), File(tmp, "root"), src.path)
        assertEquals(1, rc, out)
        assertTrue(out.contains("refusing it"), out)
        assertFalse(File(tmp, "root").exists())
    }

    @Test
    fun `a missing or truncated file fails the build`(@TempDir tmp: File) {
        val pinned = pomPinning(tmp, sha256("x".toByteArray()))
        assertTrue(run(pinned, File(tmp, "r1"), File(tmp, "none.gz").path).first != 0)
        val cut = File(tmp, "cut.gz").also { gz(it, ByteArray(4096) { 7 }) }.let { f ->
            File(tmp, "half.gz").apply { writeBytes(f.readBytes().copyOf(20)) } }
        assertTrue(run(pinned, File(tmp, "r2"), cut.path).first != 0)
        assertFalse(File(tmp, "r1").exists() || File(tmp, "r2").exists())
    }

    @Test
    fun `plain http and any other scheme are refused before anything is fetched`(@TempDir tmp: File) {
        val pinned = pomPinning(tmp, sha256("x".toByteArray()))
        for (src in listOf("http://extensions.duckdb.org/v1.1.3/linux_amd64/httpfs.duckdb_extension.gz", "ftp://x/y.gz", "x.gz")) {
            val (rc, out) = run(pinned, File(tmp, "r"), src)
            assertEquals(2, rc, out)
            assertTrue(out.contains("https only"), out)
        }
    }

    @Test
    fun `a pom without the pin fails the build`(@TempDir tmp: File) {
        val noPin = File(tmp, "pom.xml").apply { writeText("<project><properties><duckdb.version>1.1.3</duckdb.version><duckdb.platform>linux_amd64_gcc4</duckdb.platform></properties></project>") }
        val (rc, out) = run(noPin, File(tmp, "r"), File(tmp, "x.gz").path)
        assertEquals(2, rc, out)
        assertTrue(out.contains("no duckdb.httpfs.sha256"), out)
    }

    /** SM 12-15: the image had put the file where the driver never reads (linux_amd64), and prod fetched its own over
     *  plain http at the first query, for months. The driver on the test classpath is the one the image ships: its
     *  own platform and version must be the pom's, or this build fails before a wrong directory can reach an image. */
    @Test
    fun `the pinned platform and version are the ones the shipped duckdb_jdbc driver reads extensions for`() {
        java.sql.DriverManager.getConnection("jdbc:duckdb:").use { c ->
            c.createStatement().use { st ->
                val platform = st.executeQuery("PRAGMA platform").use { it.next(); it.getString(1) }
                val version = st.executeQuery("SELECT version()").use { it.next(); it.getString(1) }
                assertEquals(prop("duckdb.platform"), platform, "duckdb.platform must be the driver's own extension platform")
                assertEquals("v" + prop("duckdb.version"), version, "duckdb.version must be the driver's own version")
            }
        }
    }
}
