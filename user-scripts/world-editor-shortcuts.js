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

    // Popups shown when the World Editor opens. Only popups containing one of these, plus the
    // two the editor button walks through, are ever hidden or clicked.
    const EDITOR_INFO_TEXTS = ["You're now editing the world that you're currently playing in"];
    const EDITOR_CONFIRM_TEXT = "Are you sure you want to view/edit the design of this world?";
    const OPTIONAL_FEATURES_LABEL = "Show optional features";
    const WORLD_DESIGN_LABEL = "View/edit world design";

    const EDIT_TURN_SELECTOR = '[title="Edit text for this turn (Storyteller mode only)"] button';
    // Turn buttons IW hides when Storyteller mode is off.
    const STORYTELLER_SELECTOR = [
        '[title="Reveal secret information for this turn (Storyteller mode only)"]',
        '[title="Edit tracked items (Storyteller mode only)"]',
        '[title="World debug tools"]',
    ].join(", ");
    const CHARACTER_SELECTOR = '[title="Show details of your character"]';

    const BUTTON_CLASS = "iw-open-world-editor";
    const HIDDEN_CLASS = "iw-editor-popup-hidden";
    const STYLE_ID = "iw-world-editor-shortcuts-style";

    // How long to wait for each step. IW can take 40 seconds to answer.
    const STEP_TIMEOUT_MS = 90000;

    const style = document.createElement("style");
    style.id = STYLE_ID;
    style.textContent = `
      .modal.${HIDDEN_CLASS} { visibility: hidden !important; }
      body:has(.modal.${HIDDEN_CLASS}) .modal-backdrop { opacity: 0 !important; }
    `;
    document.head.appendChild(style);

    function isShown(node) {
        return !!node && node.getClientRects().length > 0;
    }

    function findShown(selector, root = document) {
        return Array.from(root.querySelectorAll(selector)).find(isShown) || null;
    }

    // Ignores empty modals, which IW can leave behind.
    function openModals() {
        return Array.from(document.querySelectorAll(".modal")).filter(
            (modal) => isShown(modal) && modal.textContent.trim() !== ""
        );
    }

    // ---- World Editor: skip the info popup ----

    // Info popups being dismissed -> { timer, clicked }
    const infoPopups = new Map();

    function isEditorInfo(modal) {
        return EDITOR_INFO_TEXTS.some((text) => modal.textContent.includes(text));
    }

    function dismissEditorInfo(modals) {
        // Forget popups that closed, in case IW reuses the element.
        for (const [modal, popup] of infoPopups) {
            if (modals.includes(modal) && isEditorInfo(modal)) continue;
            clearTimeout(popup.timer);
            infoPopups.delete(modal);
            modal.classList.remove(HIDDEN_CLASS);
        }
        for (const modal of modals.filter(isEditorInfo)) {
            if (!infoPopups.has(modal)) {
                modal.classList.add(HIDDEN_CLASS);
                // Never leave an invisible popup blocking the page if it doesn't close.
                const timer = setTimeout(() => modal.classList.remove(HIDDEN_CLASS), 3000);
                infoPopups.set(modal, { timer, clicked: false });
            }
            const popup = infoPopups.get(modal);
            const ok = modal.querySelector("button.btn-success");
            // The button can render after the text.
            if (!ok || popup.clicked) continue;
            popup.clicked = true;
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

    // null, or the step being waited for: "edit-turn" -> "confirm" -> "loading"
    let openingStep = null;
    let openingTimer = null;
    // Popups hidden while opening the editor.
    const walkedPopups = new Set();

    function setOpeningStep(step) {
        openingStep = step;
        clearTimeout(openingTimer);
        if (step !== null) {
            openingTimer = setTimeout(() => setOpeningStep(null), STEP_TIMEOUT_MS);
        } else {
            for (const modal of walkedPopups) modal.classList.remove(HIDDEN_CLASS);
            walkedPopups.clear();
        }
        document.querySelectorAll(`.${BUTTON_CLASS} button`).forEach(showProgress);
    }

    // Swap the globe for a spinner while the editor opens.
    function showProgress(button) {
        const busy = openingStep !== null;
        button.disabled = busy;
        const icon = button.querySelector("i");
        icon.classList.toggle("fa-globe", !busy);
        icon.classList.toggle("fa-spinner", busy);
        icon.classList.toggle("fa-spin", busy);
    }

    function startOpeningEditor() {
        const editTurn = findShown(EDIT_TURN_SELECTOR);
        if (openingStep !== null || !editTurn || editTurn.disabled || openModals().length) return;
        setOpeningStep("edit-turn");
        editTurn.click();
    }

    function hideWalkedPopup(modal) {
        walkedPopups.add(modal);
        modal.classList.add(HIDDEN_CLASS);
    }

    // IW only exposes the current world's editor through the Edit Turn popup, so walk that
    // path with its popups hidden.
    function continueOpeningEditor(modals) {
        if (openingStep === null) return;
        for (const modal of modals) {
            if (walkedPopups.has(modal) || isEditorInfo(modal)) continue;
            const design = Array.from(modal.querySelectorAll("button")).find(
                (button) => button.textContent.trim() === WORLD_DESIGN_LABEL
            );
            if (openingStep === "edit-turn" && design) {
                hideWalkedPopup(modal);
                setOpeningStep("confirm");
                design.click();
                return;
            }
            if (openingStep === "confirm" && modal.textContent.includes(EDITOR_CONFIRM_TEXT)) {
                const ok = modal.querySelector("button.btn-success");
                if (!ok) return;
                hideWalkedPopup(modal);
                setOpeningStep("loading");
                ok.click();
                return;
            }
            // Anything else, such as an error or a popup opened by hand, needs attention.
            setOpeningStep(null);
            return;
        }
        // The editor has replaced the turn screen.
        if (openingStep === "loading" && !findShown(EDIT_TURN_SELECTOR)) setOpeningStep(null);
    }

    function createEditorButton() {
        const item = document.createElement("div");
        item.className = `flow-panel-item anvil-always-inline-container ${BUTTON_CLASS}`;
        item.innerHTML = `
          <div class="align-left anvil-spacing-above-none anvil-spacing-below-none anvil-component-icon-present left-icon anvil-role-mini-button anvil-inlinable anvil-button anvil-component"
               title="View/edit world design for this game (Storyteller mode only)" anvil-role="mini-button">
            <button type="button" class="btn btn-default to-disable" aria-label="View/edit world design"
                    style="max-width: 100%; padding-right: 10px; padding-left: 10px;"><i
              class="anvil-component-icon left fa fa-globe left-icon" aria-hidden="true"></i></button>
          </div>`;
        const button = item.querySelector("button");
        button.addEventListener("click", startOpeningEditor);
        showProgress(button);
        return item;
    }

    function canOpenEditor() {
        const editTurn = findShown(EDIT_TURN_SELECTOR);
        if (!editTurn) return false;
        // IW keeps Edit Turn visible with Storyteller mode off, but grays it out with an inline
        // color. The other buttons can be missing for other reasons, such as no tracked items.
        return editTurn.style.color === "" || findShown(STORYTELLER_SELECTOR) !== null;
    }

    function updateEditorButton() {
        const character = canOpenEditor() ? findShown(CHARACTER_SELECTOR) : null;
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
        checkOptionalFeatures();
        updateEditorButton();
    }

    function onChange() {
        // Handle popups before the browser paints, so they never flash up. This also works in
        // background tabs, where animation frames don't run.
        const modals = openModals();
        dismissEditorInfo(modals);
        continueOpeningEditor(modals);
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
