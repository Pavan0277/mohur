#!/usr/bin/env python3
"""Writes the two shortcuts Mohur ships with, signs them on this Mac, and puts them in the app.

Import to Mohur     find old bank messages, format each one, hand them all over in one go
Catch new payments  one automation per word; each new bank message goes to Mohur

Usage: make-shortcuts.py [--unsigned DIR]
"people-who-know-me" signing happens on this Mac and works on your own devices only. The file carries your Apple Account's
signing identity, so make new ones with --mode anyone before giving the app to anybody else.
"""
import pathlib, plistlib, re, subprocess, sys, tempfile, uuid

ROOT = pathlib.Path(__file__).resolve().parent.parent
TEAM = re.search(r"^DEVELOPMENT_TEAM *= *(\w+)", (ROOT / "App.xcconfig").read_text(), re.M)[1]
APP = "app.paisa." + TEAM
FIND, LOOP, LOOP_END, TEXT = (f"0A15A000-0000-4000-8000-00000000000{i}" for i in range(1, 5))
# Any one of these is enough. Mohur itself decides what is really a payment.
WORDS = ["debited", "credited", "spent", "withdrawn", "Sent Rs", "Received Rs", "deposited", "refund", "used for", "transaction of", "txn of", "Payment of"]


def field(name, title, extra=()):
    """One property of the message the loop is on."""
    return {"Type": "Variable", "VariableName": "Repeat Item", "Aggrandizements": [
        {"Type": "WFPropertyVariableAggrandizement", "PropertyName": title,
         "PropertyUserInfo": {"WFLinkEntityContentPropertyUserInfoPropertyIdentifier": name}}, *extra]}


def output(uuid, name):
    return {"Value": {"Type": "ActionOutput", "OutputUUID": uuid, "OutputName": name}, "WFSerializationType": "WFTextTokenAttachment"}


HOLE = "\ufffc"
template, parts = "", {}
for literal, token in [("@@paisa\ndate: ", field("date", "Date", [{"Type": "WFDateFormatVariableAggrandizement", "WFDateFormatStyle": "ISO 8601", "WFISO8601IncludeTime": True}])),
                       ("\nfrom: ", field("author", "Sender")), ("\n", field("body", "Body"))]:
    template += literal
    parts[f"{{{len(template)}, 1}}"] = token
    template += HOLE

actions = [
    ("com.apple.MobileSMS.MessageEntity", {
        "UUID": FIND,
        "AppIntentDescriptor": {"TeamIdentifier": "0000000000", "BundleIdentifier": "com.apple.MobileSMS", "Name": "Messages", "AppIntentIdentifier": "MessageEntity"},
        "WFContentItemFilter": {"WFSerializationType": "WFContentPredicateTableTemplate", "Value": {
            "WFActionParameterFilterPrefix": 0, "WFContentPredicateBoundedDate": False,
            "WFActionParameterFilterTemplates": [{"Property": "Body", "Operator": 99, "Removable": True, "Values": {"String": w, "Unit": 4}} for w in WORDS]}},
    }),
    ("is.workflow.actions.repeat.each", {"GroupingIdentifier": LOOP, "WFControlFlowMode": 0, "WFInput": output(FIND, "Message")}),
    ("is.workflow.actions.gettext", {"UUID": TEXT, "WFTextActionText": {"WFSerializationType": "WFTextTokenString", "Value": {"string": template, "attachmentsByRange": parts}}}),
    ("is.workflow.actions.repeat.each", {"UUID": LOOP_END, "GroupingIdentifier": LOOP, "WFControlFlowMode": 2}),
    (APP + ".ImportMessages", {
        "AppIntentDescriptor": {"TeamIdentifier": TEAM, "BundleIdentifier": APP, "Name": "Mohur", "AppIntentIdentifier": "ImportMessages"},
        "messages": output(LOOP_END, "Repeat Results"),
    }),
]


def incoming(prop):
    """Part of the message that set the automation off, written the way Shortcuts' own editor stores it.
    "Shortcut Input" (ExtensionInput) is a separate variable, and it arrived empty on the phone."""
    return {"WFSerializationType": "WFTextTokenString", "Value": {"string": HOLE, "attachmentsByRange": {"{0, 1}": {
        "Type": "TriggerOutput", "TriggerIdentifier": "WFMessageTrigger",
        "Aggrandizements": [{"Type": "WFPropertyVariableAggrandizement", "PropertyName": prop}]}}}}


live_actions = [(APP + ".LogPaymentAlert", {
    "AppIntentDescriptor": {"TeamIdentifier": TEAM, "BundleIdentifier": APP, "Name": "Mohur", "AppIntentIdentifier": "LogPaymentAlert"},
    "text": incoming("Content"), "sender": incoming("Sender"),
})]
live_triggers = [{
    # New ids every time, so a rebuilt shortcut can't clash with the triggers of a copy that is already on the phone.
    "WFTriggerUUID": str(uuid.uuid4()).upper(), "WFTriggerIdentifier": "WFMessageTrigger",
    "WFTriggerSerializedParameters": {"WFMessageConditions": {"WFSerializationType": "WFContentPredicateTableTemplate", "Value": {
        "WFContentPredicateBoundedDate": False, "WFActionParameterFilterPrefix": 1,
        "WFActionParameterFilterTemplates": [{"Property": "Message", "Operator": 1, "Removable": False, "Values": {"Text": w}}]}}},
} for w in ["debited", "credited", "spent", "withdrawn", "Sent Rs", "deposited"]]


def shortcut(actions, triggers=()):
    return {
        "WFWorkflowActions": [{"WFWorkflowActionIdentifier": i, "WFWorkflowActionParameters": p} for i, p in actions],
        "WFWorkflowTriggers": list(triggers),
        "WFWorkflowClientVersion": "4000.0.0", "WFWorkflowMinimumClientVersion": 900, "WFWorkflowMinimumClientVersionString": "900",
        "WFWorkflowIcon": {"WFWorkflowIconStartColor": 4274264319, "WFWorkflowIconGlyphNumber": 59771},
        "WFWorkflowImportQuestions": [], "WFWorkflowInputContentItemClasses": ["WFMessageContentItem", "WFStringContentItem"] if triggers else [],
        "WFWorkflowOutputContentItemClasses": [], "WFWorkflowTypes": [], "WFWorkflowHasShortcutInputVariables": bool(triggers), "WFQuickActionSurfaces": [],
    }


if __name__ == "__main__":
    app = ROOT / "Paisa"
    out = pathlib.Path(sys.argv[2]) if sys.argv[1:2] == ["--unsigned"] else pathlib.Path(tempfile.mkdtemp())
    for name, s in {"Import to Mohur": shortcut(actions), "Catch new payments": shortcut(live_actions, live_triggers)}.items():
        raw = out / f"{name}.unsigned.shortcut"
        raw.write_bytes(plistlib.dumps(s, fmt=plistlib.FMT_BINARY))
        if sys.argv[1:2] != ["--unsigned"]:
            subprocess.run(["shortcuts", "sign", "--mode", "people-who-know-me", "--input", raw, "--output", app / f"{name}.shortcut"], check=True, stderr=subprocess.DEVNULL)
            print("signed", name)
