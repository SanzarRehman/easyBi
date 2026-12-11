/**
 * Screens that arrive with the next backend wave. 'on' = real screen, 'soon' = the rail shows the item and its
 * route shows a "coming soon" page, 'off' = hidden everywhere. Flip to 'on' when the screen ships.
 */
export type FeatureState = 'on' | 'soon' | 'off';

export type FeatureName = 'feed' | 'routines' | 'conversations';

export const FEATURES: Readonly<Record<FeatureName, FeatureState>> = {
  feed: 'on',
  routines: 'on',
  /** Saved Ask conversations (history in the section panel). */
  conversations: 'on',
};
