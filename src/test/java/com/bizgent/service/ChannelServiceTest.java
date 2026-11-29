package com.bizgent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.bizgent.domain.ChannelConnection;
import com.bizgent.domain.Store;
import com.bizgent.mapper.ChannelConnectionMapper;

class ChannelServiceTest {

    private final RequestData data = mock(RequestData.class);
    private final ChannelConnectionMapper mapper = mock(ChannelConnectionMapper.class);
    private final ChannelService service = new ChannelService(data, mapper);

    ChannelServiceTest() {
        Store store = new Store();
        store.setStoreId(9L);
        when(data.store()).thenReturn(store);
    }

    @Test
    void 연결하면_앞의_골뱅이와_공백을_떼고_로그인_매장에_DEMO로_저장한다() {
        ChannelConnection c = service.connectInstagram("  @moment.cafe_01 ");

        ArgumentCaptor<ChannelConnection> saved = ArgumentCaptor.forClass(ChannelConnection.class);
        verify(mapper).insert(saved.capture());
        assertThat(saved.getValue().getStoreId()).isEqualTo(9L);
        assertThat(saved.getValue().getChannelCode()).isEqualTo("INSTAGRAM");
        assertThat(saved.getValue().getAccountName()).isEqualTo("moment.cafe_01");
        assertThat(saved.getValue().getConnectMethod()).isEqualTo("DEMO");
        assertThat(c.getConnectedAt()).isNotNull();
    }

    @Test
    void 계정명_형식이_틀리면_400이고_저장하지_않는다() {
        for (String bad : new String[] { null, "", "@", "모먼트카페", "moment cafe", "a".repeat(31) }) {
            assertThatThrownBy(() -> service.connectInstagram(bad))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        verify(mapper, never()).insert(any());
    }

    @Test
    void 이미_연결돼_있거나_동시에_저장되면_409() {
        when(mapper.findConnected(9L, "INSTAGRAM")).thenReturn(new ChannelConnection());
        assertThatThrownBy(() -> service.connectInstagram("moment"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(mapper, never()).insert(any());

        when(mapper.findConnected(9L, "INSTAGRAM")).thenReturn(null);
        doThrow(new DuplicateKeyException("UK_CHANNEL_CONNECTION_1")).when(mapper).insert(any());
        assertThatThrownBy(() -> service.connectInstagram("moment"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void 해제는_로그인_매장의_인스타그램만_바꾼다() {
        service.disconnectInstagram();
        verify(mapper).disconnect(9L, "INSTAGRAM");
    }
}
