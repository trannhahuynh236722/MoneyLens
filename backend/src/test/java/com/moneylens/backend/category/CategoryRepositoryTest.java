package com.moneylens.backend.category;

import com.moneylens.backend.category.CategoryRepository.CategoryRow;
import java.sql.ResultSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CategoryRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CategoryRepository repository = new CategoryRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void findVisibleCategoriesScopesUserAndActiveSystemCategories() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getLong("category_id")).thenReturn(10L);
        when(rs.getObject("user_id", Long.class)).thenReturn(null);
        when(rs.getString("name")).thenReturn("Ăn uống");
        when(rs.getString("type")).thenReturn("EXPENSE");
        when(rs.getString("icon_key")).thenReturn("food");
        when(rs.getString("color_hex")).thenReturn("#FFE9CF");
        when(rs.getBoolean("is_default")).thenReturn(true);
        when(rs.getBoolean("is_active")).thenReturn(true);

        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(invocation -> {
            RowMapper<CategoryRow> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        var rows = repository.findVisibleCategories(101L, "EXPENSE", false);
        assertEquals(1, rows.size());
        assertNull(rows.getFirst().userId());
        assertEquals("Ăn uống", rows.getFirst().name());
        assertTrue(rows.getFirst().defaultCategory());

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(101L), eq("EXPENSE"));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE (user_id = ? OR (user_id IS NULL AND is_active = 1))"));
        assertTrue(normalized.contains("AND is_active = 1"));
        assertTrue(normalized.contains("AND type = ?"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void mutationAndUserQueriesScopeByUserIdWithoutGapLocking() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L))).thenReturn(List.of());
        repository.findUserCategories(101L);

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(101L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE user_id = ? ORDER BY category_id ASC"));
        assertFalse(normalized.contains("FOR UPDATE"));

        when(jdbc.update(anyString(), eq(0), eq(0), eq(11L), eq(101L))).thenReturn(1);
        assertEquals(1, repository.updateArchiveState(11L, 101L, false, false));

        var updateSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(updateSql.capture(), eq(0), eq(0), eq(11L), eq(101L));
        assertTrue(updateSql.getValue().replaceAll("\\s+", " ").trim().contains("WHERE category_id = ? AND user_id = ?"));
    }
}
