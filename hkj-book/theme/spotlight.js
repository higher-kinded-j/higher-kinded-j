(function() {
    'use strict';

    // A band of cards says what a version brings: a lead card that always shows, and a pool of
    // others shown two at a time, with a button that shows the next two. The pool's order is
    // shuffled once per visit, from a seed kept for the browser tab's session, so the home page and
    // the release page it echoes show the same pair, and a reader who comes back to a page finds the
    // cards they left. Reloading the page moves on to the next two, as the button does, so a few
    // reloads show every card. "The Home Page Band" in docs/STYLE-GUIDE.md says how a band is written.
    //
    // Without this script the band shows its first two cards from the pool, as the stylesheet
    // says. A band of two cards or fewer, as every release before 0.6.0 has, is left alone, so a
    // re-deployed copy of an old release, built with this file, looks as it did.
    const SHOWN = 2;
    const SEED_KEY = 'hkj-spotlight-seed';
    const TURN_KEY = 'hkj-spotlight-turn:';
    // Park-Miller's minimal standard generator, enough to shuffle a handful of cards the same way
    // on every page
    const MODULUS = 2147483647;

    function read(key) {
        try {
            return sessionStorage.getItem(key);
        } catch (error) {
            return null;
        }
    }

    function write(key, value) {
        try {
            sessionStorage.setItem(key, value);
        } catch (error) {
            // Without storage each page shuffles on its own
        }
    }

    function seed() {
        const kept = Number(read(SEED_KEY));
        if (Number.isInteger(kept) && kept > 0 && kept < MODULUS) return kept;
        const fresh = 1 + Math.floor(Math.random() * (MODULUS - 1));
        write(SEED_KEY, String(fresh));
        return fresh;
    }

    /**
     * The numbers 0 to count - 1 in an order that depends only on the seed
     */
    function shuffled(count, seedValue) {
        let state = seedValue;
        const order = Array.from({ length: count }, (_, i) => i);
        for (let i = count - 1; i > 0; i--) {
            state = (state * 48271) % MODULUS;
            const j = state % (i + 1);
            [order[i], order[j]] = [order[j], order[i]];
        }
        return order;
    }

    /**
     * Whether the reader reloaded the page, rather than following a link or going back to it
     */
    function reloaded() {
        const [navigation] = performance.getEntriesByType('navigation');
        return navigation !== undefined && navigation.type === 'reload';
    }

    function titleOf(card) {
        const title = card.querySelector('strong');
        return (title ? title.textContent : card.textContent).trim();
    }

    function setUp(band) {
        const pool = Array.from(band.children).filter((element) =>
            element.classList.contains('hkj-spotlight-card') && !element.classList.contains('hkj-spotlight-lead'));
        if (pool.length <= SHOWN) return;

        const order = shuffled(pool.length, seed());
        const turns = Math.ceil(pool.length / SHOWN);
        const eyebrow = band.querySelector('.hkj-spotlight-eyebrow');
        const turnKey = TURN_KEY + (eyebrow ? eyebrow.textContent.trim() : '');
        let turn = Number(read(turnKey));
        if (!Number.isInteger(turn) || turn < 0 || turn >= turns) turn = 0;
        if (reloaded()) {
            turn = (turn + 1) % turns;
            write(turnKey, String(turn));
        }

        const foot = document.createElement('div');
        foot.className = 'hkj-spotlight-foot';

        const count = document.createElement('span');
        count.className = 'hkj-spotlight-count';
        count.setAttribute('aria-hidden', 'true');

        // Read out which cards a turn brings, since the cards change where the reader is not
        const live = document.createElement('span');
        live.className = 'hkj-spotlight-live';
        live.setAttribute('aria-live', 'polite');

        const more = document.createElement('button');
        more.type = 'button';
        more.className = 'hkj-spotlight-more';
        more.textContent = 'Show two more';

        function show(announce) {
            const picked = new Set();
            for (let k = 0; k < SHOWN; k++) picked.add(order[(turn * SHOWN + k) % pool.length]);
            const shown = [];
            pool.forEach((card, i) => {
                const visible = picked.has(i);
                card.hidden = !visible;
                card.classList.remove('hkj-spotlight-enter');
                if (visible) {
                    shown.push(card);
                    if (announce) {
                        // Restart the fade on a card that was already showing
                        void card.offsetWidth;
                        card.classList.add('hkj-spotlight-enter');
                    }
                }
            });
            count.textContent = `${turn + 1} of ${turns}`;
            if (announce) live.textContent = `Now showing: ${shown.map(titleOf).join('; ')}`;
        }

        more.addEventListener('click', () => {
            turn = (turn + 1) % turns;
            write(turnKey, String(turn));
            show(true);
        });

        foot.append(count, more, live);
        band.append(foot);
        band.classList.add('hkj-spotlight-pooled');
        show(false);
    }

    function init() {
        document.querySelectorAll('.content .hkj-spotlight:not(.hkj-spotlight-pooled)').forEach(setUp);
    }

    // The book loads its scripts after the page, so the band is there already, and setting it up
    // before the page has finished loading keeps the first pair from flashing up before the shuffled one
    if (document.readyState === 'loading' && !document.querySelector('.content .hkj-spotlight')) {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();
