package dk.bjarkebjarke.tally.account

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File

// trace: M2-115

/** A documents provider over one real file: it opens it exactly as the mode asks, through Android's own parseMode. */
class OneFileProvider : ContentProvider() {
    lateinit var file: File

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))

    override fun onCreate() = true

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<String>?,
    ) = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ) = 0
}

/** M2-115 (review D-02): replacing an older export leaves none of its text behind. */
@RunWith(RobolectricTestRunner::class)
class ExportOverwriteTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val uri = Uri.parse("content://tally.test.files/tally-export.json")

    private fun overwrite(
        before: String,
        content: String,
    ): String {
        val file = folder.newFile().apply { writeText(before) }
        val provider =
            Robolectric
                .buildContentProvider(OneFileProvider::class.java)
                .create(ProviderInfo().apply { authority = "tally.test.files" })
                .get()
        provider.file = file
        val resolver = ApplicationProvider.getApplicationContext<android.app.Application>().contentResolver
        openForExport(resolver, uri)!!.use { it.write(content.toByteArray()) }
        return file.readText()
    }

    @Test
    fun aShorterExportLeavesNothingOfTheLongerFile() {
        overwrite("""{"lists":[1,2,3,4,5,6,7,8]}""", """{"lists":[]}""") shouldBe """{"lists":[]}"""
    }

    @Test
    fun aLongerExportAndAnEmptyTargetAreWrittenWhole() {
        overwrite("old", "a longer export") shouldBe "a longer export"
        overwrite("", "first") shouldBe "first"
    }
}
