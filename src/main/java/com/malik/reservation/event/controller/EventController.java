package com.malik.reservation.event.controller;

import com.malik.reservation.event.dto.EventResponse;
import com.malik.reservation.event.service.EventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;

    @Operation(
            summary = "List published events",
            description = "Returns a paginated list of published events."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Published events retrieved successfully"
    )
    @GetMapping
    public Page<EventResponse> getPublishedEvents(@PageableDefault(size = 10, sort = "startTime", direction = Sort.Direction.ASC) Pageable pageable) {
        return eventService.getPublishedEvents(pageable);
    }

    @Operation(
            summary = "Get a published event",
            description = "Returns details of a published event by its ID."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Published event retrieved successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = EventResponse.class)
            )
    )
    @GetMapping("/{id}")
    public EventResponse getPublishedEvent(@PathVariable UUID id) {
        return eventService.getPublishedEvent(id);
    }
}
