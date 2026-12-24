import dev.lumia.lumichan.avatar.LumiAvatarImportResult
import dev.lumia.lumichan.avatar.LumiAvatarPackageImporter
import java.io.File
import java.util.Collections
import java.util.zip.ZipFile
import kotlin.system.exitProcess

/**
 * Regression harness for the isolated case-collision fixture (Phase 4H.31).
 *
 * This is NOT a copy of importer logic: it compiles the actual production
 * [LumiAvatarPackageImporter] source (pure JVM, no Android dependencies)
 * together with this file and runs a real import of the generated
 * case-collision.zip. It prints every ZIP entry name (`ENTRY=<name>`, from
 * the central directory via java.util.zip) and the importer's own result
 * classification. The regression script asserts on that output plus the
 * packages directory being left empty.
 *
 * Usage: <fixture.zip> <packagesDir>
 */
fun main(args: Array<String>) {
    if (args.size < 2) {
        System.err.println("usage: CaseCollisionImportCheck <fixture.zip> <packagesDir>")
        exitProcess(2)
    }
    val fixture = File(args[0])
    val packagesDir = File(args[1])

    ZipFile(fixture).use { zip ->
        Collections.list(zip.entries()).forEach { entry -> println("ENTRY=" + entry.name) }
    }

    packagesDir.mkdirs()
    val result = LumiAvatarPackageImporter.importZip(
        archive = fixture.inputStream(),
        packagesDirectory = packagesDir,
        packageId = "case-collision-check",
    )
    when (result) {
        is LumiAvatarImportResult.Success -> println("UNEXPECTED_SUCCESS")
        is LumiAvatarImportResult.Failure -> println("FAILURE_REASON=" + result.reason.name)
    }
}
