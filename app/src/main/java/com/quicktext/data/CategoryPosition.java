package com.quicktext.data;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "category_positions")
public class CategoryPosition {
    @NonNull @PrimaryKey public final String name;
    public final int position;

    public CategoryPosition(@NonNull String name, int position) {
        this.name = name;
        this.position = position;
    }
}
