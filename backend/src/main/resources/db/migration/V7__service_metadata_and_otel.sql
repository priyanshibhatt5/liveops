ALTER TABLE monitored_services ADD COLUMN tier VARCHAR(40) NOT NULL DEFAULT 'STANDARD';
ALTER TABLE monitored_services ADD COLUMN runtime VARCHAR(64);
ALTER TABLE monitored_services ADD COLUMN version_tag VARCHAR(64);
ALTER TABLE monitored_services ADD COLUMN prometheus_scrape_url VARCHAR(500);
ALTER TABLE monitored_services ADD COLUMN metadata_json TEXT;
