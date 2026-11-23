package com.quicktext.data;
import android.content.Context;
import androidx.room.*;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.annotation.NonNull;
@Database(entities={Phrase.class,CategoryPosition.class},version=3,exportSchema=false) public abstract class QuickTextDatabase extends RoomDatabase {
 public abstract PhraseDao phraseDao(); private static volatile QuickTextDatabase instance;
 private static final Migration MIGRATION_1_2 = new Migration(1, 2) { public void migrate(@NonNull SupportSQLiteDatabase db) { db.execSQL("ALTER TABLE phrases ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0"); db.execSQL("UPDATE phrases SET sortOrder = -id"); } };
 private static final Migration MIGRATION_2_3 = new Migration(2, 3) {
     @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
         db.execSQL("CREATE TABLE category_positions (name TEXT NOT NULL PRIMARY KEY, position INTEGER NOT NULL)");
     }
 };
 public static QuickTextDatabase get(Context context){if(instance==null){synchronized(QuickTextDatabase.class){if(instance==null)instance=Room.databaseBuilder(context.getApplicationContext(),QuickTextDatabase.class,"quicktext.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3).build();}}return instance;}
}
