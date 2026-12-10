package com.pesabook.api.dto;

import java.util.List;

/**
 * One page of the review queue. nextCursor is null on the last page.
 */
public record ReviewQueueResponse(List<TransferResponse> items, String nextCursor) {
}
