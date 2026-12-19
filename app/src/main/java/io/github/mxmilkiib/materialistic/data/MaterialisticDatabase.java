package io.github.mxmilkiib.materialistic.data;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.room.ColumnInfo;
import androidx.room.Dao;
import androidx.room.Database;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.PrimaryKey;
import androidx.room.Query;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.BaseColumns;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.util.List;

@Database(
        entities = {
                MaterialisticDatabase.SavedStory.class,
                MaterialisticDatabase.ReadStory.class,
                MaterialisticDatabase.Readable.class
        },
        version = 6,
        exportSchema = false)
public abstract class MaterialisticDatabase extends RoomDatabase {

    private static final String BASE_URI = "content://io.github.mxmilkiib.materialistic";

    private static MaterialisticDatabase sInstance;
    private final MutableLiveData<Uri> mLiveData = new MutableLiveData<>();

    public static synchronized MaterialisticDatabase getInstance(Context context) {
        if (sInstance == null) {
            sInstance = setupBuilder(Room.databaseBuilder(context.getApplicationContext(),
                    MaterialisticDatabase.class,
                    DbConstants.DB_NAME))
                    .build();
        }
        return sInstance;
    }

    @VisibleForTesting
    protected static Builder<MaterialisticDatabase> setupBuilder(Builder<MaterialisticDatabase> builder) {
        return builder.addMigrations(new Migration(3, 4) {
            @Override
            public void migrate(@NonNull SupportSQLiteDatabase database) {
                database.execSQL(DbConstants.SQL_CREATE_SAVED_TABLE);
                database.execSQL(DbConstants.SQL_INSERT_FAVORITE_SAVED);
                database.execSQL(DbConstants.SQL_DROP_FAVORITE_TABLE);

                database.execSQL(DbConstants.SQL_CREATE_READ_TABLE);
                database.execSQL(DbConstants.SQL_INSERT_VIEWED_READ);
                database.execSQL(DbConstants.SQL_DROP_VIEWED_TABLE);

                database.execSQL(DbConstants.SQL_CREATE_READABLE_TABLE);
                database.execSQL(DbConstants.SQL_INSERT_READABILITY_READABLE);
                database.execSQL(DbConstants.SQL_DROP_READABILITY_TABLE);
            }
        }, new Migration(4, 5) {
            @Override
            public void migrate(@NonNull SupportSQLiteDatabase database) {
                database.execSQL(DbConstants.SQL_DEDUPE_SAVED_TABLE);
                database.execSQL(DbConstants.SQL_DEDUPE_READ_TABLE);
                database.execSQL(DbConstants.SQL_DEDUPE_READABLE_TABLE);

                database.execSQL(DbConstants.SQL_CREATE_SAVED_ITEM_ID_INDEX);
                database.execSQL(DbConstants.SQL_CREATE_READ_ITEM_ID_INDEX);
                database.execSQL(DbConstants.SQL_CREATE_READABLE_ITEM_ID_INDEX);
            }
        }, new Migration(5, 6) {
            @Override
            public void migrate(@NonNull SupportSQLiteDatabase database) {
                database.execSQL(DbConstants.SQL_ALTER_SAVED_ADD_TYPE);
            }
        });
    }

    public static Uri getBaseSavedUri() {
        return Uri.parse(BASE_URI).buildUpon().appendPath("saved").build();
    }

    public static Uri getBaseReadUri() {
        return Uri.parse(BASE_URI).buildUpon().appendPath("read").build();
    }

    public abstract SavedStoriesDao getSavedStoriesDao();

    public abstract ReadStoriesDao getReadStoriesDao();

    public abstract ReadableDao getReadableDao();

    public LiveData<Uri> getLiveData() {
        return mLiveData;
    }

    public void setLiveValue(Uri uri) {
        mLiveData.setValue(uri);
        // clear notification Uri after notifying all active observers
        mLiveData.setValue(null);
    }

    public Uri createReadUri(String itemId) {
        return MaterialisticDatabase.getBaseReadUri().buildUpon().appendPath(itemId).build();
    }

    @Entity(tableName = "read", indices = {@Index(value = "itemid", unique = true)})
    public static class ReadStory {
        @PrimaryKey(autoGenerate = true)
        @ColumnInfo(name = "_id")
        private int id;
        @ColumnInfo(name = "itemid")
        private String itemId;

        public ReadStory(String itemId) {
            this.itemId = itemId;
        }

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getItemId() {
            return itemId;
        }

        public void setItemId(String itemId) {
            this.itemId = itemId;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;

            ReadStory readStory = (ReadStory) o;

            if (id != readStory.id) return false;
            return itemId != null ? itemId.equals(readStory.itemId) : readStory.itemId == null;
        }

        @Override
        public int hashCode() {
            int result = id;
            result = 31 * result + (itemId != null ? itemId.hashCode() : 0);
            return result;
        }
    }

    @Entity(tableName = "readable", indices = {@Index(value = "itemid", unique = true)})
    public static class Readable {
        @PrimaryKey(autoGenerate = true)
        @ColumnInfo(name = "_id")
        private int id;
        @ColumnInfo(name = "itemid")
        private String itemId;
        private String content;

        public Readable(String itemId, String content) {
            this.itemId = itemId;
            this.content = content;
        }

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getItemId() {
            return itemId;
        }

        public void setItemId(String itemId) {
            this.itemId = itemId;
        }

        public String getContent() {
            return content;
        }

        public void setContent(String content) {
            this.content = content;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;

            Readable readable = (Readable) o;

            if (id != readable.id) return false;
            if (itemId != null ? !itemId.equals(readable.itemId) : readable.itemId != null)
                return false;
            return content != null ? content.equals(readable.content) : readable.content == null;
        }

        @Override
        public int hashCode() {
            int result = id;
            result = 31 * result + (itemId != null ? itemId.hashCode() : 0);
            result = 31 * result + (content != null ? content.hashCode() : 0);
            return result;
        }
    }

    @Entity(tableName = "saved", indices = {@Index(value = "itemid", unique = true)})
    public static class SavedStory {
        @PrimaryKey(autoGenerate = true)
        @ColumnInfo(name = "_id")
        private int id;
        @ColumnInfo(name = "itemid")
        private String itemId;
        private String url;
        private String title;
        private String time;
        private String type;

        static SavedStory from(WebItem story) {
            SavedStory savedStory = new SavedStory();
            savedStory.itemId = story.getId();
            savedStory.url = story.getUrl();
            savedStory.title = story.getDisplayedTitle();
            savedStory.type = story.getType();
            savedStory.time = String.valueOf(story instanceof Favorite ?
                    ((Favorite) story).getTime() :
                    String.valueOf(System.currentTimeMillis()));
            return savedStory;
        }

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getItemId() {
            return itemId;
        }

        public void setItemId(String itemId) {
            this.itemId = itemId;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        public String getTime() {
            return time;
        }

        public void setTime(String time) {
            this.time = time;
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }
    }

    @Dao
    public interface SavedStoriesDao {
        @Query("SELECT * FROM saved ORDER BY time DESC")
        LiveData<List<SavedStory>> selectAll();

        @Query("SELECT * FROM saved ORDER BY time DESC")
        Cursor selectAllToCursor();

        @Query("SELECT * FROM saved WHERE title LIKE '%' || :query || '%' ORDER BY time DESC")
        Cursor searchToCursor(String query);

        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void insert(SavedStory... savedStories);

        // Merge semantics for backup restore: existing local rows win over
        // older backup copies, and the row id reports what actually landed
        @Insert(onConflict = OnConflictStrategy.IGNORE)
        long insertIgnore(SavedStory savedStory);

        @Query("SELECT * FROM saved")
        List<SavedStory> selectAllSync();

        @Query("DELETE FROM saved")
        int deleteAll();

        @Query("DELETE FROM saved WHERE itemid = :itemId")
        int deleteByItemId(String itemId);

        @Query("DELETE FROM saved WHERE title LIKE '%' || :query || '%'")
        int deleteByTitle(String query);

        @Query("SELECT * FROM saved WHERE itemid = :itemId")
        @Nullable
        SavedStory selectByItemId(String itemId);
    }

    @Dao
    public interface ReadStoriesDao {
        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void insert(ReadStory readStory);

        @Insert(onConflict = OnConflictStrategy.IGNORE)
        long insertIgnore(ReadStory readStory);

        @Query("SELECT * FROM read")
        List<ReadStory> selectAllSync();

        @Query("SELECT * FROM read WHERE itemid = :itemId LIMIT 1")
        ReadStory selectByItemId(String itemId);
    }

    @Dao
    public interface ReadableDao {
        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void insert(Readable readable);

        @Query("SELECT * FROM readable WHERE itemid = :itemId LIMIT 1")
        Readable selectByItemId(String itemId);
    }

    static class DbConstants {
        static final String DB_NAME = "Materialistic.db";
        static final String SQL_CREATE_READ_TABLE =
                "CREATE TABLE read (_id INTEGER NOT NULL PRIMARY KEY, itemid TEXT)";
        static final String SQL_CREATE_READABLE_TABLE =
                "CREATE TABLE readable (_id INTEGER NOT NULL PRIMARY KEY, itemid TEXT, content TEXT)";
        static final String SQL_CREATE_SAVED_TABLE =
                "CREATE TABLE saved (_id INTEGER NOT NULL PRIMARY KEY, itemid TEXT, url TEXT, title TEXT, time TEXT)";
        static final String SQL_ALTER_SAVED_ADD_TYPE =
                "ALTER TABLE saved ADD COLUMN type TEXT";
        static final String SQL_INSERT_FAVORITE_SAVED = "INSERT INTO saved SELECT * FROM favorite";
        static final String SQL_INSERT_VIEWED_READ = "INSERT INTO read SELECT * FROM viewed";
        static final String SQL_INSERT_READABILITY_READABLE = "INSERT INTO readable SELECT * FROM readability";
        static final String SQL_DEDUPE_SAVED_TABLE =
                "DELETE FROM saved WHERE itemid IS NOT NULL AND _id NOT IN " +
                        "(SELECT MAX(_id) FROM saved WHERE itemid IS NOT NULL GROUP BY itemid)";
        static final String SQL_DEDUPE_READ_TABLE =
                "DELETE FROM read WHERE itemid IS NOT NULL AND _id NOT IN " +
                        "(SELECT MAX(_id) FROM read WHERE itemid IS NOT NULL GROUP BY itemid)";
        static final String SQL_DEDUPE_READABLE_TABLE =
                "DELETE FROM readable WHERE itemid IS NOT NULL AND _id NOT IN " +
                        "(SELECT MAX(_id) FROM readable WHERE itemid IS NOT NULL GROUP BY itemid)";
        static final String SQL_CREATE_SAVED_ITEM_ID_INDEX =
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_saved_itemid` ON `saved` (`itemid`)";
        static final String SQL_CREATE_READ_ITEM_ID_INDEX =
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_read_itemid` ON `read` (`itemid`)";
        static final String SQL_CREATE_READABLE_ITEM_ID_INDEX =
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_readable_itemid` ON `readable` (`itemid`)";
        static final String SQL_DROP_FAVORITE_TABLE = "DROP TABLE IF EXISTS favorite";
        static final String SQL_DROP_VIEWED_TABLE = "DROP TABLE IF EXISTS viewed";
        static final String SQL_DROP_READABILITY_TABLE = "DROP TABLE IF EXISTS readability";
    }

    public interface FavoriteEntry extends BaseColumns {
        String COLUMN_NAME_ITEM_ID = "itemid";
        String COLUMN_NAME_URL = "url";
        String COLUMN_NAME_TITLE = "title";
        String COLUMN_NAME_TIME = "time";
        String COLUMN_NAME_TYPE = "type";
    }
}
