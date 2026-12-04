import * as React from 'react';
import { cva, type VariantProps } from 'class-variance-authority';
import { cn } from '../../lib/utils';

const alertVariants = cva(
  'relative grid w-full grid-cols-[auto_1fr] items-start gap-x-2.5 gap-y-1 rounded-md border px-3 py-2.5 text-xs leading-relaxed [&>svg]:col-start-1 [&>svg]:row-start-1 [&>svg]:size-4 [&>svg]:translate-y-0.5',
  {
    variants: {
      variant: {
        default: 'border-white/10 bg-white/[0.03] text-foreground [&>svg]:text-muted-foreground',
        info: 'border-primary/25 bg-primary/[0.06] text-orange-100/90 [&>svg]:text-primary',
        warning: 'border-amber-500/25 bg-amber-500/[0.06] text-amber-100/90 [&>svg]:text-amber-400',
        destructive: 'border-destructive/30 bg-destructive/[0.07] text-red-200 [&>svg]:text-red-400',
      },
    },
    defaultVariants: { variant: 'default' },
  },
);

const Alert = React.forwardRef<
  HTMLDivElement,
  React.ComponentProps<'div'> & VariantProps<typeof alertVariants>
>(({ className, variant, ...props }, ref) => (
  <div ref={ref} role="alert" data-slot="alert" className={cn(alertVariants({ variant }), className)} {...props} />
));
Alert.displayName = 'Alert';

const AlertTitle = React.forwardRef<HTMLDivElement, React.ComponentProps<'div'>>(({ className, ...props }, ref) => (
  <div ref={ref} data-slot="alert-title" className={cn('col-start-2 row-start-1 font-medium tracking-tight', className)} {...props} />
));
AlertTitle.displayName = 'AlertTitle';

const AlertDescription = React.forwardRef<HTMLDivElement, React.ComponentProps<'div'>>(({ className, ...props }, ref) => (
  <div ref={ref} data-slot="alert-description" className={cn('col-start-2 row-start-2 text-xs text-muted-foreground', className)} {...props} />
));
AlertDescription.displayName = 'AlertDescription';

export { Alert, AlertTitle, AlertDescription };
