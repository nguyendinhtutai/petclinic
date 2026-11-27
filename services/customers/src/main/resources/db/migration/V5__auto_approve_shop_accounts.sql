UPDATE clinic_accounts
SET approved = true
WHERE role = 'SHOP' AND approved = false;
