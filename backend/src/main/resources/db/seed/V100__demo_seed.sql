-- Demo data for the "local" profile only (never applied to Postgres by default).
-- Runs after every versioned migration (V100), so it can use V2 columns.
-- Demo password for all three users: traveler-demo
insert into users (username, display_name, role, badge_id, password_hash) values
  ('admin', 'Line Admin', 'ADMIN', 'B-0001', '{bcrypt}$2a$10$aOfbaCCz9ENbNgTMS2MY0evbJHOs9NZ2.8YbSh8gp88yzePWYllzK'),
  ('eng',   'Production Engineer', 'ENGINEER', 'B-0002', '{bcrypt}$2a$10$aOfbaCCz9ENbNgTMS2MY0evbJHOs9NZ2.8YbSh8gp88yzePWYllzK'),
  ('tech',  'Line Technician', 'TECHNICIAN', 'B-0003', '{bcrypt}$2a$10$aOfbaCCz9ENbNgTMS2MY0evbJHOs9NZ2.8YbSh8gp88yzePWYllzK');

insert into stations (code, name, kind) values
  ('STN-01', 'Kitting', 'KITTING'),
  ('STN-02', 'Frame Assembly', 'ASSEMBLY'),
  ('STN-03', 'Harness Install', 'ASSEMBLY'),
  ('STN-09', 'TVAC', 'TEST'),
  ('STN-12', 'Pack-out', 'PACKOUT');

insert into part_numbers (pn, description, tracking) values
  ('100-1001', 'Bus frame', 'LOT'),
  ('100-2231', 'Harness A', 'LOT'),
  ('100-2240', 'Connector', 'LOT'),
  ('200-0042', 'Avionics board', 'LOT_AND_SERIAL');

insert into products (pn, name, serial_prefix, revision) values ('SAT-V2', 'Satellite bus v2', 'SAT', 'B');
-- its unit serial counter (the API creates this with the product)
insert into serial_counters (name, next_value) select concat('unit_serial_p', id), 1 from products where pn = 'SAT-V2';

insert into routings (product_id, version, status, created_by, created_at, released_at)
select p.id, 1, 'RELEASED', u.id, current_timestamp, current_timestamp
from products p, users u where p.pn = 'SAT-V2' and u.username = 'admin';

insert into routing_steps (routing_id, seq, station_id, name, instructions, is_test)
select r.id, s.seq, st.id, s.name, s.instr, st.kind = 'TEST'
from routings r
join (values (1, 'STN-01', 'Kit parts', 'Pull the kit for the work order and verify against the pick list.'),
             (2, 'STN-02', 'Frame assembly', 'Mount the frame on the fixture.'),
             (3, 'STN-03', 'Harness install', 'Route harness A and seat both connectors.'),
             (4, 'STN-09', 'TVAC test', 'Automated: the TVAC station reports the result.'),
             (5, 'STN-12', 'Pack-out', 'Bag, label and crate the unit.')) as s(seq, code, name, instr)
  on true
join stations st on st.code = s.code
where r.version = 1;

insert into step_checklist_items (routing_step_id, seq, text, required)
select rs.id, c.seq, c.text, c.req
from routing_steps rs
join (values (1, 1, 'Kit complete per pick list', true),
             (2, 1, 'Frame seated on fixture', true),
             (3, 1, 'Harness routed per drawing', true),
             (3, 2, 'Photo taken', false),
             (5, 1, 'Unit bagged and labelled', true)) as c(step_seq, seq, text, req)
  on c.step_seq = rs.seq;

insert into step_part_reqs (routing_step_id, part_number_id, qty)
select rs.id, pn.id, r.qty
from routing_steps rs
join (values (2, '100-1001', 1), (3, '100-2231', 1), (3, '100-2240', 2), (3, '200-0042', 1)) as r(step_seq, pn, qty)
  on r.step_seq = rs.seq
join part_numbers pn on pn.pn = r.pn;

insert into step_measurement_specs (routing_step_id, name, unit, min_value, max_value, required)
select rs.id, 'Harness continuity', 'ohm', 0.0, 1.0, true from routing_steps rs where rs.seq = 3;
update step_measurement_specs set warn_max = 0.8 where name = 'Harness continuity';

-- Demo key for the TVAC station (local profile only): X-Api-Key: tsk_demo_STN09_local_only
insert into station_api_keys (station_id, key_prefix, key_hash, created_by, created_at)
select st.id, 'tsk_demo_STN', 'aa62619172cc8474b3660d99b03b2ff80ebc164fc366bd934269d536f0b68434', u.id, current_timestamp
from stations st, users u where st.code = 'STN-09' and u.username = 'admin';

-- Received lots. L7777 of the connector is quarantined, to show the LOT_QUARANTINED rejection.
insert into lots (part_number_id, lot_number, supplier, received_date, status, created_at)
select pn.id, l.lot, l.supplier, date '2026-12-14', l.status, current_timestamp
from part_numbers pn
join (values ('100-1001', 'L4410', 'Orbital Frames', 'ACTIVE'),
             ('100-2231', 'L5521', 'Wirecraft', 'ACTIVE'),
             ('100-2240', 'L5530', 'ConnectCo', 'ACTIVE'),
             ('100-2240', 'L7777', 'ConnectCo', 'QUARANTINED'),
             ('200-0042', 'L0907', 'Avionix', 'ACTIVE')) as l(pn, lot, supplier, status)
  on l.pn = pn.pn;
