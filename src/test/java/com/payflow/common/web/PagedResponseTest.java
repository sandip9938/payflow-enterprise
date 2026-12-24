package com.payflow.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class PagedResponseTest {

    @Test
    void mapsSpringPageMetadataAccurately() {
        List<String> source = new ArrayList<>(List.of("a", "b"));
        Page<String> page = new PageImpl<>(source, PageRequest.of(1, 2), 5);

        PagedResponse<String> response = PagedResponse.from(page);
        source.add("c");

        assertThat(response.content()).containsExactly("a", "b");
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(2);
        assertThat(response.totalElements()).isEqualTo(5);
        assertThat(response.totalPages()).isEqualTo(3);
        assertThat(response.first()).isFalse();
        assertThat(response.last()).isFalse();
        assertThat(response.hasNext()).isTrue();
        assertThat(response.hasPrevious()).isTrue();
        assertThatThrownBy(() -> response.content().add("d"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNullPageAndNullContent() {
        assertThatThrownBy(() -> PagedResponse.from(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PagedResponse<>(null, 0, 10, 0, 0, true, true, false, false))
                .isInstanceOf(NullPointerException.class);
    }
}
