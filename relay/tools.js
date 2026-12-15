// The tools Claude sees. The phone app (PhoneBridge.kt) carries them out by name.
const str = (description) => ({ type: "string", description });
const int = (description) => ({ type: "integer", description });

const obj = (properties, required = Object.keys(properties)) => ({
  type: "object",
  properties,
  required,
  additionalProperties: false,
});

export const PHONE_TOOLS = [
  {
    name: "open_app",
    title: "Open an app",
    description:
      "Open an installed app on the user's Android phone by its name (e.g. Telegram, YouTube, Camera). " +
      "If no app matches, returns the list of installed apps.",
    inputSchema: obj({ app_name: str("App name as the user said it") }),
  },
  {
    name: "set_alarm",
    title: "Set an alarm",
    description: "Set an alarm in the phone's clock app.",
    inputSchema: obj(
      { hour: int("0-23"), minute: int("0-59"), label: str("Optional label") },
      ["hour", "minute"],
    ),
  },
  {
    name: "set_timer",
    title: "Set a timer",
    description: "Start a countdown timer on the phone.",
    inputSchema: obj({ seconds: int("Length in seconds"), label: str("Optional label") }, ["seconds"]),
  },
  {
    name: "open_url",
    title: "Open a web page",
    description: "Open an http or https address in the phone's browser.",
    inputSchema: obj({ url: str("http or https URL") }),
  },
  {
    name: "web_search_in_browser",
    title: "Search in the browser",
    description: "Open a web search on the phone's screen, for when the user wants to see results there.",
    inputSchema: obj({ query: str("Search words") }),
  },
  {
    name: "flashlight",
    title: "Flashlight",
    description: "Turn the phone's flashlight on or off.",
    inputSchema: obj({ on: { type: "boolean" } }),
  },
  {
    name: "set_volume",
    title: "Set media volume",
    description: "Set the phone's media volume as a percentage, 0-100.",
    inputSchema: obj({ percent: int("0-100") }),
  },
  {
    name: "get_battery",
    title: "Battery level",
    description: "Get the phone's battery percentage and whether it is charging.",
    inputSchema: obj({}),
    annotations: { readOnlyHint: true },
  },
  {
    name: "find_contact",
    title: "Find a contact",
    description: "Search the phone's contacts by name (Latin or Cyrillic). Returns names and numbers.",
    inputSchema: obj({ name: str("Name or part of it") }),
    annotations: { readOnlyHint: true },
  },
  {
    name: "dial_number",
    title: "Open the dialer",
    description: "Open the phone's dialer with a number filled in. Does not place the call.",
    inputSchema: obj({ phone_number: str("Phone number") }),
  },
  {
    name: "call_contact",
    title: "Call",
    description:
      "Call a contact (by name) or a phone number. The phone shows the name and number and the user " +
      "must tap Ha on the phone within 45 seconds; tell them to confirm on the phone. " +
      "If several contacts match, the result lists them: ask the user which one.",
    inputSchema: obj({ contact: str("Contact name or phone number") }),
    annotations: { destructiveHint: true, openWorldHint: true },
  },
  {
    name: "send_sms",
    title: "Send an SMS",
    description:
      "Send an SMS from the phone's SIM to a contact (by name) or number. Write the message exactly as the " +
      "user said it. The phone shows the recipient and text and the user must tap Ha within 45 seconds; " +
      "tell them to confirm on the phone.",
    inputSchema: obj({ contact: str("Contact name or phone number"), message: str("Text to send") }),
    annotations: { destructiveHint: true, openWorldHint: true },
  },
];

export const STATUS_TOOL = {
  name: "phone_status",
  title: "Is the phone connected?",
  description: "Check whether the user's phone is connected to Jarvis right now.",
  inputSchema: obj({}),
  annotations: { readOnlyHint: true },
};

export const INSTRUCTIONS =
  "Jarvis controls the user's own Android phone. The user often talks in Uzbek. " +
  "Use these tools when the user asks you to do something on their phone. " +
  "Calls and SMS run only after the user taps Ha on the phone, so tell them to confirm there. " +
  "If a tool says the phone is not connected, ask them to open the Jarvis app and turn on the Claude Duet link.";
