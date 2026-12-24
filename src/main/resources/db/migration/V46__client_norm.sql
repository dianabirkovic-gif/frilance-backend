-- How many clients a person on the team can handle (Diana, Dec 24): the team load bar on «Огляд» is
-- measured against it. Null until the owner sets it.
ALTER TABLE user_account ADD COLUMN client_norm INTEGER;
