insert into logistics.inventory_items (sku, available_quantity)
values ('FUEL-UNIT', 100)
    on conflict (sku) do nothing;
