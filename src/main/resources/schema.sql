-- Products table with 24 columns
CREATE TABLE IF NOT EXISTS products (
    id BIGSERIAL PRIMARY KEY,

    -- VARCHAR fields (8)
    code VARCHAR(50) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL,
    sku VARCHAR(100),
    category VARCHAR(100),
    subcategory VARCHAR(100),
    brand VARCHAR(100),
    supplier VARCHAR(150),
    status VARCHAR(50),

    -- TEXT fields (3)
    description TEXT,
    notes TEXT,
    specifications TEXT,

    -- NUMERIC fields (5)
    price DECIMAL(12, 2),
    quantity INTEGER,
    weight DECIMAL(10, 3),
    rating DECIMAL(3, 2),
    view_count BIGINT,

    -- DATE/TIMESTAMP fields (4)
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    last_order_date DATE,
    expiration_date DATE,

    -- BOOLEAN fields (4)
    active BOOLEAN,
    featured BOOLEAN,
    in_stock BOOLEAN,
    taxable BOOLEAN
);

-- Indexes for performance
CREATE INDEX IF NOT EXISTS idx_product_code ON products(code);
CREATE INDEX IF NOT EXISTS idx_product_sku ON products(sku);
CREATE INDEX IF NOT EXISTS idx_product_category ON products(category);
CREATE INDEX IF NOT EXISTS idx_product_status ON products(status);
CREATE INDEX IF NOT EXISTS idx_product_active ON products(active);
