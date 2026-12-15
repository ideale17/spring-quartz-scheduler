package com.kji.scheduler.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.dto.AnalysisLoadRequestParamDto;
import com.kji.scheduler.dto.AnalysisLoadSourceDto;
import com.kji.scheduler.dto.AnalysisModelFieldDto;
import com.kji.scheduler.dto.AnalysisModelRequestDto;
import com.kji.scheduler.dto.AnalysisTargetColumnDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AnalysisModelMapper;

/**
 * 범위 교체 모델이 같은 원본을 다시 적재하면(모델 버전 변경) 적재 단계에서 이전 적재분을 바로 교체하는지 확인한다.
 */
class AnalysisLoadSameRawReplaceTest {

	private static final String TARGET = "\"public\".\"trade\"";

	private AnalysisLoadMapper loadMapper;
	private AnalysisModelMapper modelMapper;
	private AnalysisLoadExecutionService service;
	private AnalysisLoadSourceDto source;

	@BeforeEach
	void setUp() {
		loadMapper = mock(AnalysisLoadMapper.class);
		modelMapper = mock(AnalysisModelMapper.class);
		AnalysisModelService modelService = mock(AnalysisModelService.class);
		AnalysisTargetTablePolicy policy = mock(AnalysisTargetTablePolicy.class);

		service = new AnalysisLoadExecutionService(loadMapper, modelMapper, modelService, new ObjectMapper(), policy);

		source = new AnalysisLoadSourceDto();
		source.setAnalysisLoadSourceId(20L);
		source.setAnalysisModelId(5L);
		source.setAnalysisModelVersionId(52L);
		source.setRawDataId(1L);
		source.setStatus("RUNNING");
		source.setTargetSchema("public");
		source.setTargetTable("trade");
		source.setResultData("[{\"name\":\"a\"}]");
		source.setExecutionId("a1");
		source.setRequestId(101L);

		AnalysisModelFieldDto field = new AnalysisModelFieldDto();
		field.setTargetColumn("name");
		field.setSourceFields(List.of("name"));
		field.setConvertType("DIRECT");
		AnalysisModelRequestDto detail = new AnalysisModelRequestDto();
		detail.setFields(List.of(field));

		AnalysisTargetColumnDto column = new AnalysisTargetColumnDto();
		column.setColumnName("name");
		column.setDataType("text");

		AnalysisLoadRequestParamDto param = new AnalysisLoadRequestParamDto();
		param.setParamLocation("QUERY");
		param.setParamName("LAWD_CD");
		param.setParamValue("11110");

		when(loadMapper.findAnalysisLoadSource(20L)).thenReturn(source);
		when(modelService.getAnalysisModelVersionDetail(5L, 52L)).thenReturn(detail);
		when(modelMapper.findTargetColumnList("public", "trade")).thenReturn(List.of(column));
		when(modelMapper.findAnalysisModelScopeParams(5L)).thenReturn(List.of("LAWD_CD"));
		when(loadMapper.findRequestParams(101L)).thenReturn(List.of(param));
		when(loadMapper.findExecutionChainRootId("a1")).thenReturn("a1");
		when(loadMapper.insertLoadRow(eq(TARGET), eq(20L), any(Integer.class), any())).thenReturn(1);
		when(loadMapper.updateLoadScope(eq(20L), anyString(), anyString(), eq("a1"))).thenReturn(1);
		when(loadMapper.markLoadSuccess(20L, 1)).thenReturn(1);
	}

	@Test
	void replacesPreviousLoadOfSameRawDataBeforeMarkingSuccess() {
		source.setLoadStrategy("REPLACE_SCOPE");
		when(loadMapper.findPreviousLoadsOfRawData(5L, 1L, 20L)).thenReturn(List.of(10L));
		when(loadMapper.markLoadReplaced(10L, 20L)).thenReturn(1);

		service.executeLoad(20L);

		InOrder order = inOrder(loadMapper);
		order.verify(loadMapper).updateLoadScope(eq(20L), anyString(), anyString(), eq("a1"));
		order.verify(loadMapper).deleteLoadRowsByLoadSource(TARGET, 10L);
		order.verify(loadMapper).markLoadReplaced(10L, 20L);
		order.verify(loadMapper).markLoadSuccess(20L, 1);
	}

	@Test
	void appendModelKeepsPreviousLoads() {
		source.setLoadStrategy("APPEND");

		service.executeLoad(20L);

		verify(loadMapper, never()).findPreviousLoadsOfRawData(any(), any(), any());
		verify(loadMapper, never()).deleteLoadRowsByLoadSource(anyString(), any());
		verify(loadMapper).markLoadSuccess(20L, 1);
	}
}
