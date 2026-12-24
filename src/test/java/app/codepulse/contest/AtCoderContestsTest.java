package app.codepulse.contest;

import app.codepulse.common.Http;
import app.codepulse.contest.source.AtCoderContests;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class AtCoderContestsTest {
    @Test
    void parsesUpcomingTable() {
        String html = """
                <div id="contest-table-upcoming"><table><tbody>
                <tr><td><a><time class="fixtime">2026-12-26 21:00:00+0900</time></a></td>
                    <td><span>Ⓐ</span> <a href="/contests/abc490">AtCoder Beginner Contest 490</a></td>
                    <td>01:40</td><td>- 1999</td></tr>
                </tbody></table></div>""";
        Http http = new Http(new ObjectMapper()) {
            @Override
            public String get(String url) {
                return html;
            }
        };
        var list = new AtCoderContests(http).upcoming();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).externalId()).isEqualTo("abc490");
        assertThat(list.get(0).startAt()).isEqualTo(Instant.parse("2026-12-26T12:00:00Z"));
        assertThat(list.get(0).endAt()).isEqualTo(Instant.parse("2026-12-26T13:40:00Z"));
    }
}
