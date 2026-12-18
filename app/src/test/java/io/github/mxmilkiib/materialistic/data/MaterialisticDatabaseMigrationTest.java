package io.github.mxmilkiib.materialistic.data;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.room.Room;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class MaterialisticDatabaseMigrationTest {

    @Test
    public void migration45DedupesAndEnforcesItemIds() {
        Context context = RuntimeEnvironment.getApplication();
        String databaseName = "migration-test-" + System.nanoTime() + ".db";
        createVersion4Database(context, databaseName);

        MaterialisticDatabase database = MaterialisticDatabase.setupBuilder(
                Room.databaseBuilder(context, MaterialisticDatabase.class, databaseName))
                .allowMainThreadQueries()
                .build();
        try {
            MaterialisticDatabase.SavedStory saved =
                    database.getSavedStoriesDao().selectByItemId("duplicate");
            MaterialisticDatabase.ReadStory read =
                    database.getReadStoriesDao().selectByItemId("duplicate");
            MaterialisticDatabase.Readable readable =
                    database.getReadableDao().selectByItemId("duplicate");

            assertEquals("new", saved.getTitle());
            assertEquals(2, read.getId());
            assertEquals("new", readable.getContent());
            assertEquals(1, countRows(database, "saved", "duplicate"));
            assertEquals(1, countRows(database, "read", "duplicate"));
            assertEquals(1, countRows(database, "readable", "duplicate"));

            MaterialisticDatabase.SavedStory replacement = new MaterialisticDatabase.SavedStory();
            replacement.setItemId("duplicate");
            replacement.setUrl("https://example.com/replacement");
            replacement.setTitle("replacement");
            replacement.setTime("300");
            database.getSavedStoriesDao().insert(replacement);
            database.getReadStoriesDao().insert(new MaterialisticDatabase.ReadStory("duplicate"));
            database.getReadableDao().insert(new MaterialisticDatabase.Readable("duplicate", "replacement"));

            assertEquals("replacement",
                    database.getSavedStoriesDao().selectByItemId("duplicate").getTitle());
            assertEquals("replacement",
                    database.getReadableDao().selectByItemId("duplicate").getContent());
            assertEquals(1, countRows(database, "saved", "duplicate"));
            assertEquals(1, countRows(database, "read", "duplicate"));
            assertEquals(1, countRows(database, "readable", "duplicate"));
        } finally {
            database.close();
        }
    }

    private static void createVersion4Database(Context context, String databaseName) {
        File databaseFile = context.getDatabasePath(databaseName);
        databaseFile.getParentFile().mkdirs();
        SQLiteDatabase legacyDatabase = SQLiteDatabase.openOrCreateDatabase(databaseFile, null);
        try {
            legacyDatabase.execSQL(MaterialisticDatabase.DbConstants.SQL_CREATE_SAVED_TABLE);
            legacyDatabase.execSQL(MaterialisticDatabase.DbConstants.SQL_CREATE_READ_TABLE);
            legacyDatabase.execSQL(MaterialisticDatabase.DbConstants.SQL_CREATE_READABLE_TABLE);
            legacyDatabase.execSQL("INSERT INTO saved VALUES " +
                    "(1, 'duplicate', 'https://example.com/old', 'old', '100'), " +
                    "(2, 'duplicate', 'https://example.com/new', 'new', '200'), " +
                    "(3, 'unique', 'https://example.com/unique', 'unique', '150')");
            legacyDatabase.execSQL("INSERT INTO read VALUES (1, 'duplicate'), (2, 'duplicate')");
            legacyDatabase.execSQL("INSERT INTO readable VALUES (1, 'duplicate', 'old'), (2, 'duplicate', 'new')");
            legacyDatabase.setVersion(4);
        } finally {
            legacyDatabase.close();
        }
    }

    private static int countRows(MaterialisticDatabase database, String table, String itemId) {
        Cursor cursor = database.getOpenHelper().getReadableDatabase()
                .query("SELECT COUNT(*) FROM " + table + " WHERE itemid = ?", new Object[]{itemId});
        try {
            cursor.moveToFirst();
            return cursor.getInt(0);
        } finally {
            cursor.close();
        }
    }
}
