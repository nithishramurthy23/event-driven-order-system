package com.ordersystem.inventory.api;

import com.ordersystem.inventory.domain.InventoryItem;
import com.ordersystem.inventory.domain.InventoryItemRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read-only endpoints so you can watch stock move while the saga runs. */
@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryItemRepository items;

    public InventoryController(InventoryItemRepository items) {
        this.items = items;
    }

    // A small response record instead of returning the entity directly, so the
    // internal "version" column used for locking never leaks into the API.
    public record StockResponse(String sku, String name, int available, int reserved) {
        static StockResponse from(InventoryItem item) {
            return new StockResponse(item.getSku(), item.getName(), item.getAvailable(), item.getReserved());
        }
    }

    @GetMapping
    public List<StockResponse> all() {
        return items.findAll().stream().map(StockResponse::from).toList();
    }

    @GetMapping("/{sku}")
    public ResponseEntity<StockResponse> one(@PathVariable String sku) {
        // Optional chain: found -> 200 with the body, not found -> 404.
        return items.findById(sku)
                .map(StockResponse::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
