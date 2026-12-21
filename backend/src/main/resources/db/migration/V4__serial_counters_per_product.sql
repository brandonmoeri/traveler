-- Unit serials move from one database sequence per product to one serial_counters row per product,
-- 'unit_serial_p{productId}', read FOR UPDATE like the other counters. The application therefore never
-- creates database objects at runtime. On PostgreSQL, V4_1 carries each existing sequence's position over
-- and drops the sequences.
insert into serial_counters (name, next_value)
select concat('unit_serial_p', id), 1 from products;
