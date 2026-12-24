package com.nexora.dashboard.port;

import com.nexora.dashboard.application.DashboardViewer;
import com.nexora.dashboard.dto.DashboardSummaryResponse;

/** Aggregates the tickets visible to the current viewer. */
public interface DashboardSummaryQuery {

    DashboardSummaryResponse query(DashboardViewer viewer);
}
