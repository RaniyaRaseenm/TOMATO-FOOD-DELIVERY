import { MapPin, ArrowUpRight, UtensilsCrossed } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { MenuItemResponse, RestaurantResponse } from '../../api/types';
import { formatShortAddress, getIllustrativeRestaurantImage } from '../../lib/catalog';
import { Badge } from '../ui/Badge';

interface RestaurantCardProps {
  restaurant: RestaurantResponse;
  menuItems?: MenuItemResponse[];
  index: number;
}

export function RestaurantCard({ restaurant, menuItems, index }: RestaurantCardProps) {
  const imageSrc = getIllustrativeRestaurantImage(
    restaurant.name,
    menuItems?.map((i) => i.name) ?? [],
    index,
  );
  const availableCount = menuItems?.filter((i) => i.available).length;

  return (
    <Link
      to={`/customer/restaurants/${restaurant.id}`}
      className="group flex flex-col overflow-hidden rounded-2xl border border-line bg-surface shadow-[var(--shadow-card)] transition-all duration-200 hover:-translate-y-1 hover:border-line-strong hover:shadow-[var(--shadow-elevated)] focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-brand-500/25"
    >
      {/* Card Image */}
      <div className="relative aspect-[16/10] w-full overflow-hidden bg-stone-100">
        <img
          src={imageSrc}
          alt={`Illustrative cuisine visual for ${restaurant.name}`}
          loading="lazy"
          className={`h-full w-full object-cover transition-transform duration-500 ease-out group-hover:scale-105 ${
            restaurant.open ? '' : 'grayscale-[55%] opacity-85'
          }`}
        />
        <div
          aria-hidden="true"
          className="pointer-events-none absolute inset-0 bg-gradient-to-t from-black/55 via-black/10 to-transparent"
        />

        {/* Real status badge */}
        <div className="absolute left-3 top-3">
          <Badge
            className={
              restaurant.open
                ? 'bg-white/95 text-herb shadow-sm backdrop-blur-sm'
                : 'bg-stone-900/80 text-white shadow-sm backdrop-blur-sm'
            }
          >
            <span
              className={`h-1.5 w-1.5 rounded-full ${
                restaurant.open ? 'bg-emerald-500' : 'bg-stone-400'
              }`}
            />
            {restaurant.open ? 'Open now' : 'Closed'}
          </Badge>
        </div>

        {/* Real dish count overlay when menu loaded */}
        {typeof availableCount === 'number' && (
          <div className="absolute bottom-3 left-3 inline-flex items-center gap-1.5 rounded-lg bg-black/60 px-2.5 py-1 text-xs font-medium text-white backdrop-blur-sm">
            <UtensilsCrossed className="h-3 w-3" />
            <span>
              {availableCount} {availableCount === 1 ? 'dish' : 'dishes'}
            </span>
          </div>
        )}
      </div>

      {/* Card Content — strictly real backend fields */}
      <div className="flex flex-1 flex-col justify-between gap-3 p-4 sm:p-5">
        <div className="space-y-1.5">
          <div className="flex items-start justify-between gap-2">
            <h3 className="font-display text-lg font-bold leading-snug text-ink transition-colors group-hover:text-brand-600">
              {restaurant.name}
            </h3>
            <ArrowUpRight className="mt-0.5 h-4 w-4 shrink-0 text-stone-400 transition-all duration-200 group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-brand-500" />
          </div>

          <p className="flex items-start gap-1.5 text-sm leading-snug text-ink-muted">
            <MapPin className="mt-0.5 h-3.5 w-3.5 shrink-0 text-brand-500" />
            <span className="line-clamp-2">{formatShortAddress(restaurant.address)}</span>
          </p>
        </div>

        <div className="flex items-center justify-between border-t border-line/80 pt-3">
          <span className="text-xs font-medium text-ink-subtle">
            {restaurant.open ? 'Accepting menu browsing' : 'Currently closed'}
          </span>
          <span className="text-xs font-semibold text-brand-600 transition-colors group-hover:text-brand-700">
            View menu
          </span>
        </div>
      </div>
    </Link>
  );
}
