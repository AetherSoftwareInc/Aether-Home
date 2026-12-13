// Frontplatte mit 60 × 48 mm und je nach Aufbau optionaler LED-Anzeige.
difference() {
    cube([60, 48, 3]);
    translate([30, 20, -1]) cylinder(h = 5, d = 7.3, $fn = 48);
    for (x = [8 : 6 : 50])
        translate([x, 39, -1]) cylinder(h = 5, d = 3.2, $fn = 28);
    for (x = [4, 56], y = [4, 44])
        translate([x, y, -1]) cylinder(h = 5, d = 3.1, $fn = 28);
}
