package com.malik.reservation.event.controller;

import com.malik.reservation.event.dto.CreateEventRequest;
import com.malik.reservation.event.dto.EventResponse;
import com.malik.reservation.event.dto.UpdateEventRequest;
import com.malik.reservation.event.entity.EventStatus;
import com.malik.reservation.event.service.EventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/events")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "Bearer Authentication")
public class AdminEventController {

    private final EventService eventService;

    @Operation(summary = "Create an event")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "Event created successfully",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = EventResponse.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid request data",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication required",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Administrator role required",
                    content = @Content
            )
    })
    @PostMapping
    public ResponseEntity<EventResponse> createEvent(@Valid @RequestBody CreateEventRequest request) {
        EventResponse response = eventService.createEvent(request);

        URI location = ServletUriComponentsBuilder
                .fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.id())
                .toUri();

        return ResponseEntity.created(location).body(response);
    }

    @Operation(summary = "Update an event")
    @ApiResponse(
            responseCode = "200",
            description = "Event updated successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = EventResponse.class)
            )
    )
    @PutMapping("/{id}")
    public ResponseEntity<EventResponse> updateEvent(@PathVariable UUID id, @Valid @RequestBody UpdateEventRequest request) {
        EventResponse response = eventService.updateEvent(id, request);
        return ResponseEntity.ok(response);
    }

    @Operation(summary = "Publish an event")
    @ApiResponse(
            responseCode = "200",
            description = "Event published successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = EventResponse.class)
            )
    )
    @PostMapping("/{id}/publish")
    public ResponseEntity<EventResponse> publishEvent(@PathVariable UUID id) {
        EventResponse response = eventService.publishEvent(id);
        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "List events",
            description = "Returns a paginated list of events, optionally filtered by status."
    )
    @GetMapping
    public Page<EventResponse> getAllEvents(@RequestParam(required = false) EventStatus status,
                @PageableDefault(size = 10, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return eventService.getAllEvents(status, pageable);
    }

    @Operation(summary = "Get an event by ID")
    @ApiResponse(
            responseCode = "200",
            description = "Event retrieved successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = EventResponse.class)
            )
    )
    @GetMapping("/{id}")
    public EventResponse getEventById(@PathVariable UUID id) {
        return eventService.getEventById(id);
    }
}
