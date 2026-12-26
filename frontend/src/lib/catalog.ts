/** Formats a backend numeric price into INR currency matching the backend's expected currency ("INR"). */
const inrFormatter = new Intl.NumberFormat('en-IN', {
  style: 'currency',
  currency: 'INR',
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});

export function formatPrice(amount: number): string {
  return inrFormatter.format(amount);
}

/** Category filter taxonomy derived purely from client-side keyword matching against real backend item/restaurant names. */
export interface FoodCategory {
  id: string;
  label: string;
  image: string;
  keywords: string[];
}

export const FOOD_CATEGORIES: FoodCategory[] = [
  {
    id: 'all',
    label: 'All',
    image: '/images/hero-feast.jpg',
    keywords: [],
  },
  {
    id: 'pizza',
    label: 'Pizza',
    image: '/images/dish-pizza.jpg',
    keywords: ['pizza', 'margherita', 'pasta', 'italian'],
  },
  {
    id: 'biryani',
    label: 'Biryani',
    image: '/images/dish-biryani.jpg',
    keywords: ['biryani', 'rice', 'pulao'],
  },
  {
    id: 'curries',
    label: 'Curries & Breads',
    image: '/images/dish-curry.jpg',
    keywords: ['paneer', 'curry', 'masala', 'naan', 'roti', 'butter', 'tikka', 'gravy', 'tandoor'],
  },
  {
    id: 'south-indian',
    label: 'South Indian',
    image: '/images/dish-dosa.jpg',
    keywords: ['dosa', 'idli', 'vada', 'sambar', 'uttapam'],
  },
  {
    id: 'drinks',
    label: 'Drinks',
    image: '/images/dish-drink.jpg',
    keywords: ['lassi', 'mango', 'juice', 'shake', 'tea', 'coffee', 'drink', 'smoothie', 'beverage'],
  },
];

/**
 * Selects a tasteful static illustrative image based on keywords in a real dish name.
 * Note: Always treated as a generic category visual, never misrepresented as an uploaded backend photo.
 */
export function getIllustrativeDishImage(dishName: string, description?: string | null): string {
  const hay = `${dishName} ${description ?? ''}`.toLowerCase();
  if (/pizza|pasta|margherita|italian|calzone/.test(hay)) return '/images/dish-pizza.jpg';
  if (/biryani|pulao|fried rice|basmati/.test(hay)) return '/images/dish-biryani.jpg';
  if (/dosa|idli|vada|sambar|uttapam|crepe/.test(hay)) return '/images/dish-dosa.jpg';
  if (/lassi|mango|shake|juice|smoothie|tea|coffee|drink|cooler|soda|yogurt/.test(hay)) {
    return '/images/dish-drink.jpg';
  }
  if (/paneer|curry|masala|naan|roti|paratha|butter|tikka|dal|korma|gravy/.test(hay)) {
    return '/images/dish-curry.jpg';
  }
  return '/images/hero-feast.jpg';
}

/**
 * Selects a cohesive static banner image for a restaurant card based on its real name/menu keywords.
 */
export function getIllustrativeRestaurantImage(
  restaurantName: string,
  menuKeywords: string[] = [],
  index = 0,
): string {
  const hay = `${restaurantName} ${menuKeywords.join(' ')}`.toLowerCase();
  if (/spice|biryani|kitchen|tandoor|masala/.test(hay)) return '/images/dish-biryani.jpg';
  if (/pizza|italia|trattoria|bistro/.test(hay)) return '/images/dish-pizza.jpg';
  if (/dosa|south|udupi|sagar/.test(hay)) return '/images/dish-dosa.jpg';
  if (/curry|dhaba|paneer|abc/.test(hay)) return '/images/dish-curry.jpg';

  const rotation = [
    '/images/dish-curry.jpg',
    '/images/dish-biryani.jpg',
    '/images/dish-pizza.jpg',
    '/images/dish-dosa.jpg',
  ];
  return rotation[index % rotation.length];
}

export function matchesCategory(text: string, categoryId: string): boolean {
  if (categoryId === 'all') return true;
  const cat = FOOD_CATEGORIES.find((c) => c.id === categoryId);
  if (!cat || cat.keywords.length === 0) return true;
  const lower = text.toLowerCase();
  return cat.keywords.some((kw) => lower.includes(kw));
}

export function formatShortAddress(address: string | null | undefined): string {
  if (!address || !address.trim()) return 'Address not listed';
  return address.trim();
}
