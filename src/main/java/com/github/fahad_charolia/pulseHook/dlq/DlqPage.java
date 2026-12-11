package com.github.fahad_charolia.pulseHook.dlq;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Documentation-only shape of the paged DLQ response (what Spring Data's {@code PagedModel} serialises to). */
@Schema(name = "DlqPage", description = "One page of dead-lettered events")
record DlqPage(
        @Schema(description = "The events on this page") List<DlqEventResponse> content,
        @Schema(description = "Paging information") PageInfo page) {

    @Schema(name = "PageInfo")
    record PageInfo(
            @Schema(description = "Page size", example = "20") long size,
            @Schema(description = "Zero-based page number", example = "0") long number,
            @Schema(description = "Total events across all pages") long totalElements,
            @Schema(description = "Total number of pages") long totalPages) {
    }
}
