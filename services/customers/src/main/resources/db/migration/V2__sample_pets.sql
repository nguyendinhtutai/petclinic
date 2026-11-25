INSERT INTO pet_types(name) VALUES ('Chó'), ('Mèo');
INSERT INTO owners(name, phone, address) VALUES
('Nguyễn An', '0000000001', 'Địa chỉ mẫu 1'),
('Trần Bình', '0000000002', 'Địa chỉ mẫu 2'),
('Lê Chi', '0000000003', 'Địa chỉ mẫu 3'),
('Phạm Dũng', '0000000004', 'Địa chỉ mẫu 4');
INSERT INTO pets(pet_code, name, birth_date, type_id, owner_id)
SELECT 'PET-' || lpad(nextval('pet_code_seq')::text, 6, '0'), name, birthday, type_id, owner_id
FROM (VALUES
    ('Mít', DATE '2021-04-05', 1, 1),
    ('Bông', DATE '2022-07-08', 2, 2),
    ('Nâu', DATE '2020-09-10', 1, 3),
    ('Mây', DATE '2023-03-16', 2, 4)
) AS sample(name, birthday, type_id, owner_id);
