export type Product = { id: string; name: string; price: number; icon: string };

export const products: Product[] = [
  { id: 'phone', name: 'Phone', price: 799, icon: '📱' },
  { id: 'headphones', name: 'Headphones', price: 199, icon: '🎧' },
  { id: 'camera', name: 'Camera', price: 549, icon: '📷' },
  { id: 'cup', name: 'Cup', price: 18, icon: '☕' },
  { id: 'book', name: 'Book', price: 24, icon: '📕' },
  { id: 'plant', name: 'Plant', price: 32, icon: '🪴' },
];

export const productOf = (id: string) => products.find((it) => it.id === id)!;
