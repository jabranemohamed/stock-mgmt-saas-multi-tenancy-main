package com.mhj.saas.services;

import com.mhj.saas.common.PageResponse;
import com.mhj.saas.requests.StockMvtRequest;
import com.mhj.saas.responses.StockMvtResponse;

public interface StockMvtService extends BasicService<StockMvtRequest, StockMvtResponse> {

    PageResponse<StockMvtResponse> findAllByProductId(final String productId, final int page, final int size);
}
