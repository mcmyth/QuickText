package com.quicktext.data;
import androidx.room.*;
import java.util.List;
import kotlinx.coroutines.flow.Flow;
@Dao public interface PhraseDao {
 String CLIPBOARD = "quicktext:clipboard-history";
 @Query("SELECT * FROM phrases WHERE (:query = '' OR instr(lower(title), lower(:query)) > 0 OR instr(lower(content), lower(:query)) > 0) AND (category = :category OR (category != '" + CLIPBOARD + "' AND (:category = '全部' OR (:category = '收藏' AND favorite = 1)))) ORDER BY CASE WHEN :category = '" + CLIPBOARD + "' THEN -id ELSE sortOrder END, id") Flow<List<Phrase>> observe(String query,String category);
 @Insert long insert(Phrase phrase); @Update void update(Phrase phrase); @Delete void delete(Phrase phrase);
 @Query("SELECT * FROM phrases WHERE category IS NOT '" + CLIPBOARD + "' ORDER BY sortOrder, id") List<Phrase> backupPhrases();
 @Query("SELECT DISTINCT p.category FROM phrases p LEFT JOIN category_positions c ON p.category = c.name WHERE p.category NOT IN ('全部', '收藏', '', '" + CLIPBOARD + "') ORDER BY c.position IS NULL, c.position, p.category COLLATE NOCASE, p.category") List<String> backupCategories();
 @Query("UPDATE phrases SET favorite = :favorite WHERE id = :id") void favorite(long id,boolean favorite);
 @Query("UPDATE phrases SET title = :title, content = :content, category = :category, favorite = :favorite, updatedAt = :updatedAt WHERE id = :id") void edit(long id, String title, String content, String category, boolean favorite, long updatedAt);
 @Query("SELECT DISTINCT p.category FROM phrases p LEFT JOIN category_positions c ON p.category = c.name WHERE p.category NOT IN ('全部', '收藏', '', '" + CLIPBOARD + "') ORDER BY c.position IS NULL, c.position, p.category COLLATE NOCASE, p.category") Flow<List<String>> categories();
 @Query("SELECT content FROM phrases WHERE category = '" + CLIPBOARD + "' ORDER BY id DESC LIMIT 1") String latestClip();
 @Query("SELECT EXISTS(SELECT 1 FROM phrases WHERE category = '" + CLIPBOARD + "' AND content = :content)") boolean clipExists(String content);
 @Query("DELETE FROM phrases WHERE id IN (SELECT id FROM phrases WHERE category = '" + CLIPBOARD + "' ORDER BY id DESC LIMIT -1 OFFSET :limit)") void trimClips(int limit);
 @Transaction default void recordClip(Phrase clip, int limit) {
     if (!clip.content.equals(latestClip())) insert(clip);
     trimClips(limit);
 }
 @Insert(onConflict = OnConflictStrategy.REPLACE) void putCategoryPosition(CategoryPosition position);
 @Query("DELETE FROM category_positions") void clearCategoryPositions();
 @Query("DELETE FROM category_positions WHERE name = :name") void deleteCategoryPosition(String name);
 @Query("UPDATE category_positions SET name = :name WHERE name = :oldName") void renameCategoryPosition(String oldName, String name);
 @Transaction default void reorderCategories(List<String> names) {
     clearCategoryPositions();
     for (int i = 0; i < names.size(); i++) putCategoryPosition(new CategoryPosition(names.get(i), i));
 }
 @Query("SELECT COALESCE(MIN(sortOrder), 0) - 1 FROM phrases") long nextOrder();
 @Query("UPDATE phrases SET sortOrder = :position WHERE id = :id") void setOrder(long id, long position);
 @Query("DELETE FROM phrases WHERE id IN (:ids)") void deleteByIds(List<Long> ids);
 @Query("UPDATE phrases SET category = :name, updatedAt = :now WHERE id IN (:ids) AND category IS NOT :name") void moveByIds(List<Long> ids, String name, long now);
 @Transaction default void moveMany(List<Long> ids, String name, long now) {
     for (int start = 0; start < ids.size(); start += 500)
         moveByIds(ids.subList(start, Math.min(start + 500, ids.size())), name, now);
 }
 @Query("SELECT EXISTS(SELECT 1 FROM phrases WHERE category COLLATE NOCASE = :name AND category != :oldName)") boolean categoryExists(String name, String oldName);
 @Query("UPDATE phrases SET category = :name, updatedAt = :now WHERE category = :oldName") int renamePhrases(String oldName, String name, long now);
 @Query("UPDATE phrases SET category = '全部', updatedAt = :now WHERE category = :name AND category NOT IN ('全部', '收藏')") int unassignCategory(String name, long now);
 @Transaction default int removeCategory(String name, long now) {
     deleteCategoryPosition(name);
     return unassignCategory(name, now);
 }
 @Transaction default void renameCategory(String oldName, String name, long now) {
     if (categoryExists(name, oldName)) throw new IllegalArgumentException("分类名称已存在");
     if (renamePhrases(oldName, name, now) == 0) throw new IllegalArgumentException("原分类已不存在");
     if (!oldName.equals(name)) {
         deleteCategoryPosition(name);
         renameCategoryPosition(oldName, name);
     }
 }
 @Transaction default void deleteMany(List<Long> ids) {
     for (int start = 0; start < ids.size(); start += 500)
         deleteByIds(ids.subList(start, Math.min(start + 500, ids.size())));
 }
 @Transaction default void reorder(List<Long> ids) { for (int i = 0; i < ids.size(); i++) setOrder(ids.get(i), i); }
}
