// The sidebar's Jam button: straight to the themes, Discord, Last.fm and speed settings.
const PALETTE = "\uE790";  // Segoe Fluent Icons: a colour palette
Ampify.ui.sidebar.addItem({ label: "Jam", icon: PALETTE, onClick: () => Ampify.ui.navigate("/ampify/settings") });
