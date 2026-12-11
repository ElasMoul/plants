package com.plantpal.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.plantpal.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

@DisplayName("Arabic users to English migration (PLA-128)")
class ArabicUsersMigrationIT extends AbstractIntegrationTest {

  private static final String SQL_FILE = "db/changelog/sql/050_arabic_users_to_english.sql";
  private static final String ROLLBACK =
      "UPDATE users SET language = previous_language WHERE previous_language = 'ar'";
  private static final String USERS_SNAPSHOT =
      "SELECT id, email, password_hash, first_name, last_name, status, language,"
          + " previous_language FROM users WHERE email LIKE ? ORDER BY id";

  @Autowired private JdbcTemplate jdbc;
  @MockBean private KafkaTemplate<String, Object> kafkaTemplate;

  @Test
  @DisplayName("moves ar to en, keeps previous value, idempotent, leaves other data and text alone")
  void migrates() throws Exception {
    String tag = "pla128-" + UUID.randomUUID() + "-";
    long ar1 = user(tag + "ar1@test.local", "ar");
    long ar2 = user(tag + "ar2@test.local", "ar");
    long en = user(tag + "en@test.local", "en");
    long fr = user(tag + "fr@test.local", "fr");
    String arText = "نبتة جميلة تحتاج إلى الماء";
    jdbc.update(
        "INSERT INTO ai_translations (id, owner_id, language, source_text, translated_text,"
            + " status) VALUES (?, ?, 'ar', 'Water weekly', ?, 'READY')",
        tag + "t-ar",
        ar1,
        arText);
    jdbc.update(
        "INSERT INTO ai_translations (id, owner_id, language, source_text, translated_text,"
            + " status) VALUES (?, ?, 'fr', 'Water weekly', 'Arroser chaque semaine', 'READY')",
        tag + "t-fr",
        fr);
    jdbc.update(
        "INSERT INTO plant_text_sections (id, user_id, kind, resource_id, section_key,"
            + " source_text, fingerprint, original_language) VALUES (?, ?, 'PLANT', 1, 'care', ?,"
            + " 'fp', 'ar')",
        tag + "s-ar",
        ar2,
        arText);

    List<Map<String, Object>> usersBefore = jdbc.queryForList(USERS_SNAPSHOT, tag + "%");
    List<Map<String, Object>> textBefore = textSnapshot(tag);

    runMigration();
    List<Map<String, Object>> afterFirst = jdbc.queryForList(USERS_SNAPSHOT, tag + "%");

    assertThat(count("SELECT count(*) FROM users WHERE language = 'ar'")).isZero();
    assertThat(lang(ar1)).containsExactly("en", "ar");
    assertThat(lang(ar2)).containsExactly("en", "ar");
    assertThat(lang(en)).containsExactly("en", null);
    assertThat(lang(fr)).containsExactly("fr", null);
    // every other users column is unchanged
    assertThat(strip(afterFirst)).isEqualTo(strip(usersBefore));

    runMigration();
    assertThat(jdbc.queryForList(USERS_SNAPSHOT, tag + "%")).isEqualTo(afterFirst);
    assertThat(lang(ar1)).containsExactly("en", "ar");

    // stored AI text is byte-identical, Arabic and non-Arabic
    assertThat(textSnapshot(tag)).isEqualTo(textBefore);
    assertThat(
            jdbc.queryForObject(
                    "SELECT translated_text FROM ai_translations WHERE id = ?",
                    String.class,
                    tag + "t-ar")
                .getBytes(StandardCharsets.UTF_8))
        .isEqualTo(arText.getBytes(StandardCharsets.UTF_8));

    // rollback restores 'ar' only for migrated rows
    jdbc.execute(ROLLBACK);
    assertThat(lang(ar1)[0]).isEqualTo("ar");
    assertThat(lang(ar2)[0]).isEqualTo("ar");
    assertThat(lang(en)[0]).isEqualTo("en");
    assertThat(lang(fr)[0]).isEqualTo("fr");
  }

  @Test
  @DisplayName("the migration records a single changeset entry and the column exists")
  void changesetApplied() {
    assertThat(
            count(
                "SELECT count(*) FROM databasechangelog WHERE id LIKE '050-arabic-users-to-english%'"))
        .isEqualTo(2);
    assertThat(
            count(
                "SELECT count(*) FROM information_schema.columns WHERE table_name = 'users'"
                    + " AND column_name = 'previous_language'"))
        .isEqualTo(1);
  }

  private void runMigration() throws Exception {
    String sql =
        new String(
            new ClassPathResource(SQL_FILE).getInputStream().readAllBytes(),
            StandardCharsets.UTF_8);
    jdbc.execute(sql);
  }

  private long user(String email, String language) {
    return jdbc.queryForObject(
        "INSERT INTO users (email, password_hash, first_name, last_name, language)"
            + " VALUES (?, 'x', 'A', 'B', ?) RETURNING id",
        Long.class,
        email,
        language);
  }

  private String[] lang(long id) {
    Map<String, Object> row =
        jdbc.queryForMap("SELECT language, previous_language FROM users WHERE id = ?", id);
    return new String[] {(String) row.get("language"), (String) row.get("previous_language")};
  }

  private long count(String sql) {
    return jdbc.queryForObject(sql, Long.class);
  }

  private List<Map<String, Object>> textSnapshot(String tag) {
    List<Map<String, Object>> all =
        jdbc.queryForList(
            "SELECT id, source_text, translated_text FROM ai_translations WHERE id LIKE ?"
                + " ORDER BY id",
            tag + "%");
    all.addAll(
        jdbc.queryForList(
            "SELECT id, source_text FROM plant_text_sections WHERE id LIKE ? ORDER BY id",
            tag + "%"));
    return all;
  }

  private static List<Map<String, Object>> strip(List<Map<String, Object>> rows) {
    return rows.stream()
        .map(
            r -> {
              Map<String, Object> m = new java.util.HashMap<>(r);
              m.remove("language");
              m.remove("previous_language");
              return m;
            })
        .toList();
  }
}
