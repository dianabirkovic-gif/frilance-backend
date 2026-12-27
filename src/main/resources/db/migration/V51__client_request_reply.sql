-- Diana, Dec 27: the agency answers a client's «Новий запит» in words, and can say it can't be done
-- (status DECLINED, which needs a reply). The client reads it in the cabinet and in Telegram.
ALTER TABLE client_request ADD COLUMN reply TEXT;
ALTER TABLE client_request ADD COLUMN replied_at TIMESTAMPTZ;
