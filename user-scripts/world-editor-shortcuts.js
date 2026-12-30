// ==UserScript==
// @name         Infinite Worlds World Editor Shortcuts
// @namespace    https://infiniteworlds.app/
// @version      1.0.0
// @description  Auto-check "Show optional features" and skip the info popup in the World Editor; add a world editor button under each story turn in Storyteller mode.
// @match        https://infiniteworlds.app/*
// @icon         https://infinite-worlds-images.us-east-1.linodeobjects.com/00000__logo_square_on_background_512.jpg
// @grant        none
// @run-at       document-idle
// ==/UserScript==

(function () {
    "use strict";

    // Text of the popups shown when the World Editor opens. Only popups containing one of
    // these are dismissed, so confirmations and errors are never touched.
    const EDITOR_INFO_TEXTS = ["You're now editing the world that you're currently playing in"];
    const EDITOR_CONFIRM_TEXT = "Are you sure you want to view/edit the design of this world?";
    const OPTIONAL_FEATURES_LABEL = "Show optional features";
    const WORLD_DESIGN_LABEL = "View/edit world design";

    const EDIT_TURN_SELECTOR = '[title="Edit text for this turn (Storyteller mode only)"] button';
    // Turn buttons IW hides when Storyteller mode is off; any one showing means it's on. The
    // Edit Turn button is no use for this: IW only grays it out.
    const STORYTELLER_SELECTOR = [
        '[title="Reveal secret information for this turn (Storyteller mode only)"]',
        '[title="Edit tracked items (Storyteller mode only)"]',
        '[title="World debug tools"]',
    ].join(", ");
    const CHARACTER_SELECTOR = '[title="Show details of your character"]';

    const BUTTON_CLASS = "iw-open-world-editor";
    const HIDDEN_CLASS = "iw-editor-popup-hidden";
    const OPENING_CLASS = "iw-opening-world-editor";
    const STYLE_ID = "iw-world-editor-shortcuts-style";

    // If a step stalls this long, stop and show whatever popup is open.
    const STEP_TIMEOUT_MS = 20000;

    const style = document.createElement("style");
    style.id = STYLE_ID;
    style.textContent = `
      .modal.${HIDDEN_CLASS},
      body.${OPENING_CLASS} .modal { visibility: hidden !important; }
      body:has(.modal.${HIDDEN_CLASS}) .modal-backdrop,
      body.${OPENING_CLASS} .modal-backdrop { opacity: 0 !important; }
    `;
    document.head.appendChild(style);

    function isShown(node) {
        return !!node && node.getClientRects().length > 0;
    }

    function findShown(selector, root = document) {
        return Array.from(root.querySelectorAll(selector)).find(isShown) || null;
    }

    function openModals() {
        return Array.from(document.querySelectorAll(".modal")).filter(isShown);
    }

    // ---- World Editor: skip the info popup ----

    const popupTimers = new WeakMap();
    const clickedButtons = new WeakSet();

    function dismissEditorInfo() {
        for (const modal of openModals()) {
            const isInfo = EDITOR_INFO_TEXTS.some((text) => modal.textContent.includes(text));
            if (!isInfo) {
                // IW may reuse the element for a different popup. Only touch classList when
                // needed: even a no-op remove() fires the observer again, forever.
                if (popupTimers.has(modal)) {
                    clearTimeout(popupTimers.get(modal));
                    popupTimers.delete(modal);
                    modal.classList.remove(HIDDEN_CLASS);
                }
                continue;
            }
            if (!popupTimers.has(modal)) {
                modal.classList.add(HIDDEN_CLASS);
                // Never leave an invisible popup blocking the page if it doesn't close.
                popupTimers.set(
                    modal,
                    setTimeout(() => modal.classList.remove(HIDDEN_CLASS), 3000)
                );
            }
            // The button can render after the text.
            const ok = modal.querySelector("button.btn-success");
            if (!ok || clickedButtons.has(ok)) continue;
            clickedButtons.add(ok);
            ok.click();
        }
    }

    // ---- World Editor: check "Show optional features" ----

    let handledCheckbox = null;

    function checkOptionalFeatures() {
        const label = Array.from(document.querySelectorAll(".checkbox label")).find(
            (node) => node.textContent.trim() === OPTIONAL_FEATURES_LABEL && isShown(node)
        );
        const checkbox = label ? label.querySelector('input[type="checkbox"]') : null;
        // Once per editor load, so it can still be unchecked by hand.
        if (checkbox === handledCheckbox) return;
        handledCheckbox = checkbox;
        if (checkbox && !checkbox.checked) checkbox.click();
    }

    // ---- Story turn: world editor button ----

    // null, or the step being waited for: "edit-turn" -> "confirm" -> "closing"
    let openingStep = null;
    let openingTimer = null;

    function setOpeningStep(step) {
        openingStep = step;
        clearTimeout(openingTimer);
        document.body.classList.toggle(OPENING_CLASS, step !== null);
        if (step !== null) openingTimer = setTimeout(() => setOpeningStep(null), STEP_TIMEOUT_MS);
    }

    function startOpeningEditor() {
        const editTurn = findShown(EDIT_TURN_SELECTOR);
        if (openingStep !== null || !editTurn || openModals().length) return;
        setOpeningStep("edit-turn");
        editTurn.click();
    }

    // IW only exposes the current world's editor through the Edit Turn popup, so walk that
    // path with the popups hidden.
    function continueOpeningEditor() {
        if (openingStep === null) return;
        const modals = openModals();
        if (openingStep === "edit-turn") {
            const design = modals
                .flatMap((modal) => Array.from(modal.querySelectorAll("button")))
                .find((button) => button.textContent.trim() === WORLD_DESIGN_LABEL);
            if (!design) return;
            setOpeningStep("confirm");
            design.click();
        } else if (openingStep === "confirm") {
            const confirm = modals.find((modal) => modal.textContent.includes(EDITOR_CONFIRM_TEXT));
            const ok = confirm && confirm.querySelector("button.btn-success");
            if (!ok) return;
            setOpeningStep("closing");
            ok.click();
        } else if (modals.length === 0) {
            setOpeningStep(null);
        }
    }

    function createEditorButton() {
        const item = document.createElement("div");
        item.className = `flow-panel-item anvil-always-inline-container ${BUTTON_CLASS}`;
        item.innerHTML = `
          <div class="align-left anvil-spacing-above-none anvil-spacing-below-none anvil-component-icon-present left-icon anvil-role-mini-button anvil-inlinable anvil-button anvil-component"
               title="View/edit world design (Storyteller mode only)" anvil-role="mini-button">
            <button type="button" class="btn btn-default to-disable" aria-label="View/edit world design"
                    style="max-width: 100%; padding-right: 10px; padding-left: 10px;"><i
              class="anvil-component-icon left fa fa-globe left-icon" aria-hidden="true"></i></button>
          </div>`;
        item.querySelector("button").addEventListener("click", startOpeningEditor);
        return item;
    }

    function updateEditorButton() {
        const canOpen = findShown(STORYTELLER_SELECTOR) && findShown(EDIT_TURN_SELECTOR);
        const character = canOpen ? findShown(CHARACTER_SELECTOR) : null;
        const toolbar = character ? character.closest(".flow-panel-gutter") : null;
        let button = null;
        for (const existing of document.querySelectorAll(`.${BUTTON_CLASS}`)) {
            if (existing.parentElement === toolbar) button = existing;
            else existing.remove();
        }
        if (!toolbar) return;
        if (!button) button = createEditorButton();
        if (toolbar.lastElementChild !== button) toolbar.appendChild(button);
    }

    // ---- React to page changes ----

    let scheduled = false;

    function update() {
        scheduled = false;
        continueOpeningEditor();
        checkOptionalFeatures();
        updateEditorButton();
    }

    function onChange() {
        // Runs before the browser paints, so the popup never flashes up.
        dismissEditorInfo();
        // The rest runs at most once per frame.
        if (scheduled) return;
        scheduled = true;
        requestAnimationFrame(update);
    }

    new MutationObserver(onChange).observe(document.body, {
        attributes: true,
        attributeFilter: ["class", "style", "title"],
        characterData: true,
        childList: true,
        subtree: true,
    });
    onChange();
})();
