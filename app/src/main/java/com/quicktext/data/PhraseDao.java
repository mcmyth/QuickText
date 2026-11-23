package com.quicktext.data;
import androidx.room.*;
import java.util.List;
import kotlinx.coroutines.flow.Flow;
@Dao public interface PhraseDao {
 @Query("SELECT * FROM phrases WHERE (:query = '' OR title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%') AND (:category = '全部' OR (:category = '收藏' AND favorite = 1) OR category = :category) ORDER BY favorite DESC, updatedAt DESC") Flow<List<Phrase>> observe(String query,String category);
 @Insert long insert(Phrase phrase); @Update void update(Phrase phrase); @Delete void delete(Phrase phrase);
 @Query("UPDATE phrases SET favorite = :favorite WHERE id = :id") void favorite(long id,boolean favorite);
}
