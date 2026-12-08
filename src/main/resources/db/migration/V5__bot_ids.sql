-- Les robots de marche passent de "bot-N" a "bot:N": ":" est refuse a l'inscription,
-- donc aucun utilisateur reel ne peut partager leur compte. Un vrai compte "bot-N"
-- (inscrit avant la reservation de ces noms) garde ses donnees.
UPDATE orders    SET user_id   = REPLACE(user_id,   'bot-', 'bot:') WHERE user_id   IN ('bot-1','bot-2','bot-3','bot-4','bot-5','bot-6') AND user_id   NOT IN (SELECT username FROM users);
UPDATE wallets   SET user_id   = REPLACE(user_id,   'bot-', 'bot:') WHERE user_id   IN ('bot-1','bot-2','bot-3','bot-4','bot-5','bot-6') AND user_id   NOT IN (SELECT username FROM users);
UPDATE positions SET user_id   = REPLACE(user_id,   'bot-', 'bot:') WHERE user_id   IN ('bot-1','bot-2','bot-3','bot-4','bot-5','bot-6') AND user_id   NOT IN (SELECT username FROM users);
UPDATE trades    SET buyer_id  = REPLACE(buyer_id,  'bot-', 'bot:') WHERE buyer_id  IN ('bot-1','bot-2','bot-3','bot-4','bot-5','bot-6') AND buyer_id  NOT IN (SELECT username FROM users);
UPDATE trades    SET seller_id = REPLACE(seller_id, 'bot-', 'bot:') WHERE seller_id IN ('bot-1','bot-2','bot-3','bot-4','bot-5','bot-6') AND seller_id NOT IN (SELECT username FROM users);
