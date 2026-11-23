package com.quicktext.data;
import android.content.Context;
import androidx.room.*;
@Database(entities={Phrase.class},version=1,exportSchema=false) public abstract class QuickTextDatabase extends RoomDatabase {
 public abstract PhraseDao phraseDao(); private static volatile QuickTextDatabase instance;
 public static QuickTextDatabase get(Context context){if(instance==null){synchronized(QuickTextDatabase.class){if(instance==null)instance=Room.databaseBuilder(context.getApplicationContext(),QuickTextDatabase.class,"quicktext.db").build();}}return instance;}
}
