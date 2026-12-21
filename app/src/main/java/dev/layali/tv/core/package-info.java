/**
 * Layali core/page boundaries (owner architecture, 2026-12-21).
 *
 * One shared core, every page its own module on top of it:
 *   core     = navigation/focus/touch engine, player, catalog and
 *              sources, account and sync, image loading and cache.
 *   design   = the single design system (DesignTokens); pages consume
 *              it, never redeclare visual values.
 *   pages    = Home, Live, Movies, Series, Search, Account,
 *              Settings: each owns its screen and state only.
 *
 * Golden rule: no page knows another page's internals. Pages talk
 * through the core (intents, Store, policies) only, so fixing one
 * page cannot break another. New code lands in core/, design/ or a
 * page package; legacy classes in dev.layali.tv move page by page
 * with equivalence proof, never in one sweep.
 */
package dev.layali.tv.core;
