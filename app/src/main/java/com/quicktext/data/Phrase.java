package com.quicktext.data;

import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.PrimaryKey;

@Entity(tableName = "phrases")
public class Phrase {
    @PrimaryKey(autoGenerate = true) public long id;
    public String title, content, category;
    public boolean favorite;
    public int useCount;
    public long updatedAt;
    @androidx.room.ColumnInfo(defaultValue = "0") public long sortOrder;
    public Phrase(long id, String title, String content, String category, boolean favorite, int useCount, long updatedAt) { this.id=id; this.title=title; this.content=content; this.category=category; this.favorite=favorite; this.useCount=useCount; this.updatedAt=updatedAt; }
    @Ignore
    public Phrase(String title, String content, String category, boolean favorite) { this(0, title, content, category, favorite, 0, System.currentTimeMillis()); }
}
