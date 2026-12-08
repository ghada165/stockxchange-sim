-- Prix de revient unitaire (PRU) tenu par le serveur a chaque achat execute.
-- Positions existantes: on part du prix de reference du symbole (celui de la dotation initiale).
ALTER TABLE positions ADD COLUMN average_cost NUMERIC(19,4);
UPDATE positions SET average_cost = (SELECT s.reference_price FROM symbols s WHERE s.symbol = positions.symbol);
