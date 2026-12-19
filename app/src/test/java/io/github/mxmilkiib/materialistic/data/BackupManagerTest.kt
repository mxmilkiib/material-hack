package io.github.mxmilkiib.materialistic.data

import androidx.preference.PreferenceManager
import androidx.room.Room
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BackupManagerTest {

  private lateinit var database: MaterialisticDatabase
  private lateinit var backupManager: BackupManager
  private val preferences by lazy {
    PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
  }

  @Before
  fun setUp() {
    database = Room.inMemoryDatabaseBuilder(
        RuntimeEnvironment.getApplication(), MaterialisticDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    backupManager = BackupManager(database, io.reactivex.rxjava3.schedulers.Schedulers.trampoline())
    preferences.edit().clear().commit()
  }

  @After
  fun tearDown() {
    database.close()
    preferences.edit().clear().commit()
  }

  private fun savedStory(itemId: String, title: String) =
      MaterialisticDatabase.SavedStory().apply {
        this.itemId = itemId
        this.title = title
        url = "https://example.com/$itemId"
        time = "1000"
        type = "story"
      }

  @Test
  fun roundTripRestoresFavoritesReadAndPreferences() {
    database.savedStoriesDao.insert(savedStory("1", "one"), savedStory("2", "two"))
    database.readStoriesDao.insert(MaterialisticDatabase.ReadStory("9"))
    preferences.edit()
        .putBoolean("pref_bool", true)
        .putInt("pref_int", 7)
        .putString("pref_string", "value")
        .commit()

    val out = ByteArrayOutputStream()
    val exportResult = backupManager.writeBackup(out, preferences)
    assertEquals(2, exportResult.favorites)
    assertEquals(1, exportResult.read)

    // Restore into a fresh database, since merge semantics correctly skip
    // rows the destination already holds
    database.close()
    database = Room.inMemoryDatabaseBuilder(
        RuntimeEnvironment.getApplication(), MaterialisticDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    backupManager = BackupManager(database, io.reactivex.rxjava3.schedulers.Schedulers.trampoline())
    preferences.edit().clear().commit()

    val importResult = backupManager.readBackup(
        ByteArrayInputStream(out.toByteArray()), preferences)
    assertEquals(2, importResult.favorites)
    assertEquals(1, importResult.read)
    assertEquals("one", database.savedStoriesDao.selectByItemId("1")!!.title)
    assertEquals("two", database.savedStoriesDao.selectByItemId("2")!!.title)
    assertEquals("story", database.savedStoriesDao.selectByItemId("1")!!.type)
    assertEquals("9", database.readStoriesDao.selectByItemId("9")!!.itemId)
    assertTrue(preferences.getBoolean("pref_bool", false))
    assertEquals(7, preferences.getInt("pref_int", 0))
    assertEquals("value", preferences.getString("pref_string", null))
  }

  @Test
  fun mergeKeepsExistingRows() {
    database.savedStoriesDao.insert(savedStory("1", "local"))
    val out = ByteArrayOutputStream()
    backupManager.writeBackup(out, preferences)

    // The backup copy of row 1 loses to the existing local row on restore
    database.savedStoriesDao.deleteAll()
    database.savedStoriesDao.insert(savedStory("1", "current"))
    val result = backupManager.readBackup(ByteArrayInputStream(out.toByteArray()), preferences)
    assertEquals(0, result.favorites)
    assertEquals("current", database.savedStoriesDao.selectByItemId("1")!!.title)
  }

  @Test
  fun usernameNeverRoundTrips() {
    preferences.edit().putString("pref_username", "someone").commit()
    val out = ByteArrayOutputStream()
    backupManager.writeBackup(out, preferences)
    preferences.edit().clear().commit()
    backupManager.readBackup(ByteArrayInputStream(out.toByteArray()), preferences)
    assertNull(preferences.getString("pref_username", null))
  }

  @Test(expected = BackupManager.FormatException::class)
  fun unsupportedVersionRejected() {
    backupManager.readBackup(
        ByteArrayInputStream("{\"version\": 99}".toByteArray()), preferences)
  }

  @Test
  fun backupOmitsUsernameEntirely() {
    preferences.edit().putString("pref_username", "someone").commit()
    val out = ByteArrayOutputStream()
    backupManager.writeBackup(out, preferences)
    assertFalse(String(out.toByteArray()).contains("someone"))
  }
}
