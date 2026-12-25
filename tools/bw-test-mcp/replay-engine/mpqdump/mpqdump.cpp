// mpqdump <dir with the 3 MPQ files> <out dir>: writes the data files that openbw-go needs
#include "bwgame.h"
#include <filesystem>
#include <fstream>
#include <iostream>
int main(int c, char** v) {
  auto load = bwgame::data_loading::data_files_directory(v[1]);
  std::filesystem::path out = v[2];
  int ok = 0, bad = 0;
  auto dump = [&](std::string name) {
    bwgame::a_vector<uint8_t> d;
    std::string in = name; for (auto& x : in) if (x == '/') x = '\\';
    try { load(d, in.c_str()); } catch (const std::exception& e) { ++bad; std::cerr << name << ": " << e.what() << "\n"; return d; }
    for (auto& x : name) x = x == '\\' ? '/' : tolower(x);
    std::filesystem::create_directories((out / name).parent_path());
    std::ofstream(out / name, std::ios::binary).write((const char*)d.data(), d.size()); ++ok;
    return d;
  };
  for (auto n : {"units", "weapons", "upgrades", "techdata", "flingy", "sprites", "images", "orders"}) dump(std::string("arr/") + n + ".dat");
  dump("scripts/iscript.bin"); dump("triggers/Melee.trg");
  for (auto n : {"badlands", "platform", "install", "ashworld", "jungle", "desert", "ice", "twilight"}) for (auto e : {".cv5", ".vf4"}) dump(std::string("tileset/") + n + e);
  auto t = dump("arr/images.tbl");
  size_t n = t[0] | t[1] << 8;
  for (size_t i = 1; i <= n; ++i) { size_t o = t[2 * i] | t[2 * i + 1] << 8; std::string s((const char*)t.data() + o); if (!s.empty()) dump("unit/" + s); }
  std::cout << ok << " files, " << bad << " missing\n";
  return bad != 0;
}
