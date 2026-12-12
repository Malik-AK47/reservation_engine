package com.malik.reservation.resource.controller;

import com.malik.reservation.resource.dto.ResourceResponse;
import com.malik.reservation.resource.service.ResourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events/{eventId}/resources")
@RequiredArgsConstructor
@SecurityRequirement(name = "Bearer Authentication")
public class ResourceController {

    private final ResourceService resourceService;

    @Operation(
            summary = "List event resources",
            description = "Returns the resources associated with the specified event."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Event resources retrieved successfully",
            content = @Content(
                    mediaType = "application/json",
                    array = @ArraySchema(
                            schema = @Schema(implementation = ResourceResponse.class)
                    )
            )
    )
    @GetMapping
    public ResponseEntity<List<ResourceResponse>> getResourcesByEvent(@PathVariable UUID eventId) {

        return ResponseEntity.ok(resourceService.getResourcesByEvent(eventId));
    }
}