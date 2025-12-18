#!/usr/bin/env python3
"""
Generate test JSON data for bulk import testing.
Creates a JSON file with specified number of product records.

Usage:
    python generate-test-data.py -n 1000000 -o /tmp/products-1m.json
"""

import json
import random
import string
import argparse
import sys
from datetime import datetime, timedelta

# Sample data pools
CATEGORIES = ['Electronics', 'Clothing', 'Home & Garden', 'Sports', 'Books', 'Toys', 'Food', 'Health', 'Auto', 'Office']
SUBCATEGORIES = {
    'Electronics': ['Phones', 'Laptops', 'Tablets', 'Cameras', 'Audio', 'Accessories'],
    'Clothing': ['Men', 'Women', 'Kids', 'Shoes', 'Accessories', 'Sportswear'],
    'Home & Garden': ['Furniture', 'Kitchen', 'Bedroom', 'Bathroom', 'Garden', 'Decor'],
    'Sports': ['Fitness', 'Outdoor', 'Team Sports', 'Water Sports', 'Winter Sports', 'Cycling'],
    'Books': ['Fiction', 'Non-Fiction', 'Educational', 'Children', 'Comics', 'Reference'],
    'Toys': ['Action Figures', 'Board Games', 'Puzzles', 'Dolls', 'Educational', 'Outdoor'],
    'Food': ['Snacks', 'Beverages', 'Organic', 'Frozen', 'Canned', 'Fresh'],
    'Health': ['Vitamins', 'Personal Care', 'Medical', 'Fitness', 'Beauty', 'Baby'],
    'Auto': ['Parts', 'Accessories', 'Tools', 'Electronics', 'Fluids', 'Cleaning'],
    'Office': ['Supplies', 'Furniture', 'Electronics', 'Storage', 'Paper', 'Writing']
}
BRANDS = ['BrandA', 'BrandB', 'BrandC', 'BrandD', 'BrandE', 'BrandF', 'BrandG', 'BrandH', 'BrandI', 'BrandJ']
SUPPLIERS = ['Supplier1', 'Supplier2', 'Supplier3', 'Supplier4', 'Supplier5']
STATUSES = ['active', 'inactive', 'pending', 'discontinued', 'out_of_season']


def random_string(length):
    return ''.join(random.choices(string.ascii_letters + string.digits, k=length))


def random_text(min_words=10, max_words=50):
    words = ['Lorem', 'ipsum', 'dolor', 'sit', 'amet', 'consectetur', 'adipiscing', 'elit',
             'sed', 'do', 'eiusmod', 'tempor', 'incididunt', 'ut', 'labore', 'et', 'dolore',
             'magna', 'aliqua', 'enim', 'ad', 'minim', 'veniam', 'quis', 'nostrud', 'exercitation',
             'ullamco', 'laboris', 'nisi', 'aliquip', 'ex', 'ea', 'commodo', 'consequat']
    return ' '.join(random.choices(words, k=random.randint(min_words, max_words)))


def random_date(start_year=2020, end_year=2024):
    start = datetime(start_year, 1, 1)
    end = datetime(end_year, 12, 31)
    delta = end - start
    random_days = random.randint(0, delta.days)
    return (start + timedelta(days=random_days)).strftime('%Y-%m-%d')


def random_datetime(start_year=2020, end_year=2024):
    date = random_date(start_year, end_year)
    hour = random.randint(0, 23)
    minute = random.randint(0, 59)
    second = random.randint(0, 59)
    return f"{date}T{hour:02d}:{minute:02d}:{second:02d}"


def generate_product(index):
    category = random.choice(CATEGORIES)
    subcategory = random.choice(SUBCATEGORIES[category])

    product = {
        'code': f'PROD{index:08d}',
        'name': f'Product {index} - {random_string(10)}',
        'sku': f'SKU{index:08d}',
        'category': category,
        'subcategory': subcategory,
        'brand': random.choice(BRANDS),
        'supplier': random.choice(SUPPLIERS),
        'status': random.choice(STATUSES),
        'description': random_text(20, 100),
        'notes': random_text(5, 30) if random.random() > 0.3 else None,
        'specifications': random_text(10, 50) if random.random() > 0.2 else None,
        'price': round(random.uniform(0.99, 9999.99), 2),
        'quantity': random.randint(0, 10000),
        'weight': round(random.uniform(0.01, 100.0), 3),
        'rating': round(random.uniform(1.0, 5.0), 2),
        'viewCount': random.randint(0, 1000000),
        'createdAt': random_datetime(2020, 2023),
        'updatedAt': random_datetime(2023, 2024),
        'lastOrderDate': random_date(2023, 2024) if random.random() > 0.2 else None,
        'expirationDate': random_date(2024, 2026) if random.random() > 0.5 else None,
        'active': random.choice([True, False]),
        'featured': random.choice([True, False]),
        'inStock': random.choice([True, False]),
        'taxable': random.choice([True, False])
    }

    # Remove None values for cleaner JSON
    return {k: v for k, v in product.items() if v is not None}


def main():
    parser = argparse.ArgumentParser(description='Generate test product data')
    parser.add_argument('-n', '--count', type=int, default=1000000, help='Number of records (default: 1000000)')
    parser.add_argument('-o', '--output', type=str, default='/tmp/products-1m.json', help='Output file path')
    parser.add_argument('--start-index', type=int, default=1, help='Starting index for product codes (default: 1)')
    args = parser.parse_args()

    print(f"Generating {args.count:,} products to {args.output}...")
    print(f"Starting index: {args.start_index}")

    start_time = datetime.now()

    with open(args.output, 'w') as f:
        f.write('[\n')
        for i in range(args.count):
            product = generate_product(args.start_index + i)
            json_str = json.dumps(product)
            if i < args.count - 1:
                f.write(f'  {json_str},\n')
            else:
                f.write(f'  {json_str}\n')

            if (i + 1) % 100000 == 0:
                elapsed = (datetime.now() - start_time).total_seconds()
                rate = (i + 1) / elapsed
                print(f"  Generated {i + 1:,} products... ({rate:,.0f} records/sec)")

        f.write(']\n')

    elapsed = (datetime.now() - start_time).total_seconds()
    print(f"\nDone! Generated {args.count:,} products in {elapsed:.1f} seconds")
    print(f"Output file: {args.output}")

    # Print file size
    import os
    size_mb = os.path.getsize(args.output) / (1024 * 1024)
    print(f"File size: {size_mb:.1f} MB")


if __name__ == '__main__':
    main()
