package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.kji.scheduler.dto.ExternalApiCallAttemptPageDto;
import com.kji.scheduler.dto.ExternalApiCallAttemptSearchDto;
import com.kji.scheduler.dto.ExternalApiCallHistoryDto;
import com.kji.scheduler.mapper.ExternalApiCallLogMapper;
import com.kji.scheduler.mapper.ExternalApiRequestLogMapper;

class ExternalApiCallLogServiceTest {

	private final ExternalApiCallLogMapper mapper = mock(ExternalApiCallLogMapper.class);
	private final ExternalApiCallLogService service =
			new ExternalApiCallLogService(mapper, mock(ExternalApiRequestLogMapper.class));

	@Test
	void returnsPageWithCounts() {
		ExternalApiCallAttemptSearchDto search = search("E1", 2, 50);
		ExternalApiCallAttemptPageDto count = new ExternalApiCallAttemptPageDto();
		count.setTotalCount(307);
		count.setFailedCount(3);
		List<ExternalApiCallHistoryDto> content = List.of(new ExternalApiCallHistoryDto());
		when(mapper.countCallHistoryDetail("E1")).thenReturn(count);
		when(mapper.findCallHistoryDetail(search)).thenReturn(content);

		ExternalApiCallAttemptPageDto result = service.getCallHistoryDetail(search);

		assertThat(result.getContent()).isEqualTo(content);
		assertThat(result.getTotalCount()).isEqualTo(307);
		assertThat(result.getFailedCount()).isEqualTo(3);
		assertThat(result.getPage()).isEqualTo(2);
		assertThat(result.getSize()).isEqualTo(50);
	}

	@Test
	void rejectsInvalidSearchCondition() {
		for (ExternalApiCallAttemptSearchDto search : List.of(
				search(null, 1, 50), search(" ", 1, 50), search("E1", 0, 50), search("E1", 1, 0), search("E1", 1, 101))) {
			assertThatThrownBy(() -> service.getCallHistoryDetail(search)).isInstanceOf(IllegalArgumentException.class);
		}

		verifyNoInteractions(mapper);
	}

	private ExternalApiCallAttemptSearchDto search(String executionId, int page, int size) {
		ExternalApiCallAttemptSearchDto search = new ExternalApiCallAttemptSearchDto();
		search.setExecutionId(executionId);
		search.setPage(page);
		search.setSize(size);
		return search;
	}
}
